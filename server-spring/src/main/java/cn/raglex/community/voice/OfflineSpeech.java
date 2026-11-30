package cn.raglex.community.voice;

import cn.raglex.community.shared.ApiError;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Service;

/** A Windows-only, local synthesis path; no cloud endpoints or credentials. */
@Service
class OfflineSpeech {
    private static final int MAX_AUDIO_BYTES = 1_000_000;
    private static final String SCRIPT = """
            $ErrorActionPreference = 'Stop'
            Add-Type -AssemblyName System.Speech
            $reader = New-Object IO.StreamReader([Console]::OpenStandardInput(), [Text.Encoding]::UTF8)
            $text = $reader.ReadToEnd()
            $synth = New-Object System.Speech.Synthesis.SpeechSynthesizer
            try {
                $voice = $synth.GetInstalledVoices() | Where-Object { $_.Enabled -and $_.VoiceInfo.Culture.Name -eq 'zh-CN' } | Select-Object -First 1
                if (!$voice) { exit 1 }
                $synth.SelectVoice($voice.VoiceInfo.Name)
                $synth.SetOutputToWaveFile([IO.Path]::Combine([Environment]::CurrentDirectory, 'speech.wav'))
                $synth.Speak($text)
            } finally { $synth.Dispose(); $reader.Dispose() }
            $encoder = Get-Command ffmpeg.exe -CommandType Application -ErrorAction Stop
            & $encoder.Source -nostdin -v error -i speech.wav -ar 16000 -ac 1 -codec:a libmp3lame -b:a 48k speech.mp3
            exit $LASTEXITCODE
            """;
    private final Semaphore capacity = new Semaphore(2);

    String speak(String text) {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")
                || text.isBlank() || text.codePointCount(0, text.length()) > 150 || !capacity.tryAcquire()) {
            throw unavailable();
        }
        Path directory = null;
        Process process = null;
        try {
            directory = Files.createTempDirectory("raglex-local-voice-");
            String encoded = Base64.getEncoder().encodeToString(SCRIPT.getBytes(StandardCharsets.UTF_16LE));
            Path powershell = Path.of(System.getenv("SystemRoot"), "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
            process = new ProcessBuilder(powershell.toString(), "-NoProfile", "-NonInteractive", "-EncodedCommand", encoded)
                    .directory(directory.toFile()).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            try (var input = process.getOutputStream()) {
                input.write(text.getBytes(StandardCharsets.UTF_8));
            }
            if (!process.waitFor(20, TimeUnit.SECONDS) || process.exitValue() != 0) {
                throw unavailable();
            }
            Path file = directory.resolve("speech.mp3");
            if (Files.size(file) > MAX_AUDIO_BYTES) {
                throw unavailable();
            }
            byte[] audio = Files.readAllBytes(file);
            if (audio.length < 256 || !(audio[0] == 'I' && audio[1] == 'D' && audio[2] == '3'
                    || (audio[0] & 0xff) == 0xff && (audio[1] & 0xe0) == 0xe0)) {
                throw unavailable();
            }
            return Base64.getEncoder().encodeToString(audio);
        } catch (IOException error) {
            throw unavailable();
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } finally {
            stop(process);
            if (directory != null) {
                delete(directory.resolve("speech.wav"));
                delete(directory.resolve("speech.mp3"));
                delete(directory);
            }
            capacity.release();
        }
    }

    private static void stop(Process process) {
        if (process == null || !process.isAlive()) return;
        var children = process.descendants().toList();
        children.forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        boolean interrupted = Thread.interrupted();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        try {
            for (var handle : java.util.stream.Stream.concat(children.stream(),
                    java.util.stream.Stream.of(process.toHandle())).toList()) {
                while (handle.isAlive() && System.nanoTime() < deadline) {
                    try {
                        Thread.sleep(20);
                    } catch (InterruptedException cancelled) {
                        interrupted = true;
                    }
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }
    private static void delete(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            file.toFile().deleteOnExit();
        }
    }

    private static ApiError unavailable() {
        return new ApiError(503, "本地语音暂不可用，请先查看文字。");
    }
}
