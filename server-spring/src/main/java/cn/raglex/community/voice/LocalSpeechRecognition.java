package cn.raglex.community.voice;

import cn.raglex.community.shared.ApiError;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.vosk.Model;
import org.vosk.Recognizer;

/** Explicitly configured local recognition avoids using cloud quota. */
@Service
class LocalSpeechRecognition {
    private static final double MIN_WORD_CONFIDENCE = 0.92;
    private final ObjectMapper json;
    private final TencentSpeech cloud;
    private final String modelPath;
    private final boolean windowsEnabled;
    private final LocalSpeechAudio decoder;
    private final LocalSpeechGate gate = new LocalSpeechGate();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(task -> {
        Thread worker = new Thread(task, "community-local-asr");
        worker.setDaemon(true);
        return worker;
    });
    // Only used by the one local recognition worker, never loaded for cloud-only operation.
    private Model model;

    record Result(String text, boolean autoSubmit, String engine) {
        Map<String, Object> response() {
            return Map.of("text", text, "auto_submit", autoSubmit, "engine", engine);
        }
    }

    LocalSpeechRecognition(ObjectMapper json, TencentSpeech cloud,
            @Value("${COMMUNITY_VOSK_MODEL:}") String modelPath,
            @Value("${COMMUNITY_WINDOWS_ASR:false}") String windowsEnabled,
            @Value("${COMMUNITY_FFMPEG:ffmpeg}") String ffmpeg) {
        this.json = json;
        this.cloud = cloud;
        this.modelPath = modelPath.strip();
        this.windowsEnabled = Boolean.parseBoolean(windowsEnabled)
                && System.getProperty("os.name", "").startsWith("Windows");
        this.decoder = new LocalSpeechAudio(ffmpeg);
    }

    Result recognize(byte[] audio) {
        if (modelPath.isEmpty() && !windowsEnabled) {
            return new Result(cloud.recognize(audio), false, "tencent_cloud");
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(28);
        LocalSpeechGate.Slot slot;
        try {
            slot = gate.acquire(Duration.ofSeconds(3));
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw unavailable();
        }
        Future<Result> result;
        try {
            result = submit(() -> {
                try (slot) { return local(audio); }
            });
        } catch (RejectedExecutionException unavailable) {
            slot.close();
            throw unavailable();
        }
        try {
            return result.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (TimeoutException timedOut) {
            // Do not queue another native call while the existing worker is still busy.
            throw unavailable();
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof ApiError error) throw error;
            throw unavailable();
        }
    }

    private synchronized Future<Result> submit(Callable<Result> task) {
        return executor.submit(task);
    }

    private Result local(byte[] audio) {
        try (LocalSpeechAudio.Clip clip = decoder.decode(audio)) {
            if (!modelPath.isEmpty()) {
                try { return vosk(clip.pcm()); }
                catch (IOException | LinkageError | RuntimeException failure) {
                    if (failure instanceof ApiError error && error.status() == 422) throw error;
                    if (!windowsEnabled) throw unavailable();
                }
            }
            if (windowsEnabled) return new Result(decoder.windows(clip), false, "windows_local");
            throw unavailable();
        } catch (IOException failure) {
            throw unavailable();
        }
    }

    private Result vosk(byte[] pcm) throws IOException {
        if (model == null) {
            if (!Files.isDirectory(Path.of(modelPath))) throw unavailable();
            model = new Model(modelPath);
        }
        List<JsonNode> segments = new ArrayList<>();
        try (var recognizer = new Recognizer(model, 16000f)) {
            recognizer.setWords(true);
            for (int offset = 0; offset < pcm.length; offset += 6400) {
                byte[] block = java.util.Arrays.copyOfRange(pcm, offset, Math.min(pcm.length, offset + 6400));
                if (recognizer.acceptWaveForm(block, block.length)) {
                    segments.add(json.readTree(recognizer.getResult()));
                }
            }
            segments.add(json.readTree(recognizer.getFinalResult()));
        }
        return assess(segments, pcm);
    }

    static Result assess(List<JsonNode> segments, byte[] pcm) {
        Result transcript = assess(segments, pcm.length / 32000.0);
        return new Result(transcript.text(), transcript.autoSubmit() && speechCovered(segments, pcm), transcript.engine());
    }

    // Confidence cannot explain omitted audio. Fail closed if meaningful audible regions
    // are outside recognized word times (allow only short boundaries/breaths).
    private static boolean speechCovered(List<JsonNode> segments, byte[] pcm) {
        List<double[]> ranges = new ArrayList<>();
        for (JsonNode segment : segments) {
            for (JsonNode word : segment.path("result")) {
                double start = word.path("start").asDouble(-1);
                double end = word.path("end").asDouble(-1);
                if (start >= 0 && end > start) ranges.add(new double[]{start - 0.12, end + 0.12});
            }
        }
        int active = 0, uncovered = 0, consecutive = 0, longest = 0;
        // 20ms RMS windows, conservative fixed floor detects quieter omitted clauses too.
        for (int offset = 0; offset + 640 <= pcm.length; offset += 640) {
            long power = 0;
            for (int i = offset; i < offset + 640; i += 2) {
                int sample = (short) ((pcm[i] & 255) | (pcm[i + 1] << 8));
                power += (long) sample * sample;
            }
            if (power < 320L * 64 * 64) { consecutive = 0; continue; }
            active++;
            double center = (offset + 320) / 32000.0;
            boolean inside = ranges.stream().anyMatch(range -> center >= range[0] && center <= range[1]);
            if (inside) { consecutive = 0; continue; }
            uncovered++;
            longest = Math.max(longest, ++consecutive);
        }
        return active > 0 && uncovered <= 7 && uncovered * 10 <= active && longest <= 5;
    }
    static Result assess(List<JsonNode> segments, double duration) {
        var transcript = new StringBuilder();
        boolean reliable = true;
        double covered = 0;
        double lastEnd = 0;
        for (JsonNode segment : segments) {
            String text = compact(segment.path("text").asText(""));
            if (text.isEmpty()) continue;
            transcript.append(text);
            var joined = new StringBuilder();
            JsonNode words = segment.path("result");
            if (!words.isArray() || words.isEmpty()) reliable = false;
            for (JsonNode word : words) {
                String token = compact(word.path("word").asText(""));
                double confidence = word.path("conf").asDouble(-1);
                double start = word.path("start").asDouble(-1);
                double end = word.path("end").asDouble(-1);
                joined.append(token);
                if (token.isEmpty() || !Double.isFinite(confidence) || confidence < MIN_WORD_CONFIDENCE
                        || confidence > 1 || !Double.isFinite(start) || !Double.isFinite(end)
                        || start < 0 || start < lastEnd - 0.02 || end <= start || end > duration + 0.1) {
                    reliable = false;
                } else { covered += end - start; lastEnd = end; }
            }
            if (!joined.toString().equals(text)) reliable = false;
        }
        String text = transcript.toString();
        if (text.isBlank()) throw new ApiError(422, "没有识别到清晰的语音，请重录或使用文字");
        boolean trusted = reliable && text.codePointCount(0, text.length()) >= 4 && text.length() <= 500
                && duration >= 0.7 && covered >= 0.65 && covered / duration >= 0.35;
        return new Result(text, trusted, "vosk_local");
    }

    private static String compact(String value) { return value.replaceAll("\\s+", ""); }

    static ApiError unavailable() { return new ApiError(503, "本地语音服务暂不可用，请使用文字提问"); }

    @PreDestroy
    synchronized void close() {
        // Close the native model on its owning worker, after any in-flight recognition.
        if (executor.isShutdown()) return;
        executor.submit(() -> { if (model != null) model.close(); });
        executor.shutdown();
    }
}
