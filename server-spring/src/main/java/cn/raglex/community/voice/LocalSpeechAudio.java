package cn.raglex.community.voice;

import cn.raglex.community.shared.ApiError;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;

/** Decode validated recordings into bounded mono PCM; only MP3 requires ffmpeg. */
final class LocalSpeechAudio {
    private static final int MAX_PCM = 31 * 16000 * 2;
    private static final String WINDOWS_SCRIPT = """
        $ErrorActionPreference = 'Stop';
        [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false);
        Add-Type -AssemblyName System.Speech;
        $profile = [System.Speech.Recognition.SpeechRecognitionEngine]::InstalledRecognizers() |
            Where-Object { $_.Culture.Name -eq 'zh-CN' } | Select-Object -First 1;
        if (!$profile) { exit 3 }
        $speech = New-Object System.Speech.Recognition.SpeechRecognitionEngine($profile);
        try {
            $speech.LoadGrammar((New-Object System.Speech.Recognition.DictationGrammar));
            $speech.SetInputToWaveFile($env:COMMUNITY_LOCAL_ASR_WAV);
            while ($null -ne ($phrase = $speech.Recognize())) { [Console]::Write($phrase.Text) }
        } finally { $speech.Dispose() }
        """;
    private final String ffmpeg;

    LocalSpeechAudio(String ffmpeg) { this.ffmpeg = ffmpeg.isBlank() ? "ffmpeg" : ffmpeg; }

    record Clip(Path directory, byte[] pcm) implements AutoCloseable {
        @Override public void close() throws IOException {
            for (String file : List.of("input.mp3", "decoded.pcm", "decoded.wav", "transcript.txt")) {
                Files.deleteIfExists(directory.resolve(file));
            }
            Files.deleteIfExists(directory);
        }
    }

    Clip decode(byte[] audio) throws IOException {
        if (WavRecording.riff(audio)) {
            byte[] pcm = WavRecording.pcm(audio);
            return new Clip(Files.createTempDirectory("community-asr-"), pcm);
        }
        Path directory = Files.createTempDirectory("community-asr-");
        Clip cleanup = new Clip(directory, new byte[0]);
        try {
            Path source = directory.resolve("input.mp3");
            Path decoded = directory.resolve("decoded.pcm");
            Files.write(source, audio);
            var command = new ProcessBuilder(ffmpeg, "-nostdin", "-hide_banner", "-loglevel", "error",
                    "-protocol_whitelist", "file,pipe", "-f", "mp3", "-i", source.toString(), "-vn", "-sn", "-dn",
                    "-ac", "1", "-ar", "16000", "-f", "s16le", "-t", "31", "-fs", String.valueOf(MAX_PCM), decoded.toString());
            command.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            run(command, 8);
            long size = Files.size(decoded);
            if (size <= 0 || (size & 1) != 0 || size > MAX_PCM) throw unclear();
            byte[] pcm = Files.readAllBytes(decoded);
            if (!hasAudio(pcm)) throw unclear();
            return new Clip(directory, pcm);
        } catch (IOException | RuntimeException failure) {
            cleanup.close();
            throw failure;
        }
    }

    static boolean hasAudio(byte[] pcm) {
        // Reject digital silence/near-silence, not a substitute for speech confidence.
        int audible = 0;
        for (int i = 0; i + 1 < pcm.length; i += 2) {
            short sample = (short) ((pcm[i] & 255) | (pcm[i + 1] << 8));
            if (Math.abs((int) sample) >= 64) audible++;
        }
        return audible >= 160;
    }

    String windows(Clip clip) throws IOException {
        Path wav = clip.directory().resolve("decoded.wav");
        try (var stream = new AudioInputStream(new ByteArrayInputStream(clip.pcm()),
                new AudioFormat(16000, 16, 1, true, false), clip.pcm().length / 2)) {
            AudioSystem.write(stream, AudioFileFormat.Type.WAVE, wav.toFile());
        }
        Path output = clip.directory().resolve("transcript.txt");
        String executable = Path.of(System.getenv().getOrDefault("SystemRoot", "C:\\Windows"),
                "System32", "WindowsPowerShell", "v1.0", "powershell.exe").toString();
        var command = new ProcessBuilder(executable, "-NoProfile", "-NonInteractive", "-Command", WINDOWS_SCRIPT);
        command.environment().put("COMMUNITY_LOCAL_ASR_WAV", wav.toString());
        command.redirectOutput(output.toFile());
        run(command, 12);
        if (Files.size(output) > 16000) throw LocalSpeechRecognition.unavailable();
        String text = Files.readString(output, StandardCharsets.UTF_8).strip();
        if (text.isBlank()) throw unclear();
        return text;
    }

    private static void run(ProcessBuilder command, int seconds) throws IOException {
        command.redirectError(ProcessBuilder.Redirect.DISCARD);
        Process process = command.start();
        try {
            if (!process.waitFor(seconds, TimeUnit.SECONDS)) throw LocalSpeechRecognition.unavailable();
            if (process.exitValue() != 0) throw LocalSpeechRecognition.unavailable();
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw LocalSpeechRecognition.unavailable();
        } finally {
            // In particular on Windows, wait for process/file handles to close before deletion.
            if (process.isAlive()) {
                process.destroyForcibly();
                boolean interrupted = Thread.interrupted();
                while (process.isAlive()) {
                    try { process.waitFor(); }
                    catch (InterruptedException cancelled) { interrupted = true; }
                }
                if (interrupted) Thread.currentThread().interrupt();
            }
        }
    }

    private static ApiError unclear() {
        return new ApiError(422, "没有识别到清晰的语音，请重录或使用文字");
    }
}
