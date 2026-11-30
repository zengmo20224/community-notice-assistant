package cn.raglex.community.voice;

import cn.raglex.community.shared.ApiError;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class LocalSpeechGateTest {
    @Test
    void oneWaitingResidentCanProceedButThirdIsRejected() throws Exception {
        var gate = new LocalSpeechGate();
        var active = gate.acquire(Duration.ofMillis(500));
        var waiter = new FutureTask<>(() -> gate.acquire(Duration.ofSeconds(2)));
        Thread thread = new Thread(waiter);
        thread.start();
        try {
            awaitQueued(gate);
            assertThatThrownBy(() -> gate.acquire(Duration.ofSeconds(1)))
                    .isInstanceOfSatisfying(ApiError.class, error -> assertThat(error.status()).isEqualTo(429));
            assertThat(waiter.isDone()).isFalse();
            active.close();
            try (var next = waiter.get(1, TimeUnit.SECONDS)) {
                assertThat(gate.queued()).isFalse();
            }
            try (var next = gate.acquire(Duration.ZERO)) { assertThat(next).isNotNull(); }
        } finally { active.close(); thread.interrupt(); thread.join(1000); }
    }

    @Test
    void timeoutAndInterruptionReturnWaitingPermitWithoutReleasingActiveWorker() throws Exception {
        var gate = new LocalSpeechGate();
        try (var active = gate.acquire(Duration.ZERO)) {
            assertThatThrownBy(() -> gate.acquire(Duration.ofMillis(20)))
                    .isInstanceOfSatisfying(ApiError.class, error -> assertThat(error.status()).isEqualTo(429));
            assertThat(gate.queued()).isFalse();
            var result = new AtomicReference<Throwable>();
            Thread thread = new Thread(() -> {
                try (var ignored = gate.acquire(Duration.ofSeconds(2))) { result.set(new AssertionError("Unexpected admission")); }
                catch (Throwable failure) { result.set(failure); }
            });
            thread.start();
            try {
                awaitQueued(gate);
                thread.interrupt();
                thread.join(1000);
                assertThat(result.get()).isInstanceOf(InterruptedException.class);
                assertThat(gate.queued()).isFalse();
                assertThatThrownBy(() -> gate.acquire(Duration.ZERO)).isInstanceOf(ApiError.class);
            } finally { thread.interrupt(); thread.join(1000); }
        }
        try (var finalSlot = gate.acquire(Duration.ZERO)) { assertThat(finalSlot).isNotNull(); }
    }

    private void awaitQueued(LocalSpeechGate gate) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
        while (!gate.queued() && System.nanoTime() < deadline) Thread.sleep(5);
        assertThat(gate.queued()).isTrue();
    }
}
