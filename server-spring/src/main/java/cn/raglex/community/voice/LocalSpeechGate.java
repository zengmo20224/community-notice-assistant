package cn.raglex.community.voice;

import cn.raglex.community.shared.ApiError;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** One active recognizer and at most one resident briefly waiting for it. */
final class LocalSpeechGate {
    private final Semaphore admitted = new Semaphore(2);
    private final Semaphore worker = new Semaphore(1, true);

    Slot acquire(Duration wait) throws InterruptedException {
        if (!admitted.tryAcquire()) throw busy();
        boolean acquired = false;
        try {
            acquired = worker.tryAcquire(wait.toNanos(), TimeUnit.NANOSECONDS);
            if (!acquired) throw busy();
            return new Slot();
        } finally {
            if (!acquired) admitted.release();
        }
    }

    boolean queued() { return worker.hasQueuedThreads(); }

    final class Slot implements AutoCloseable {
        private final AtomicBoolean released = new AtomicBoolean();
        @Override public void close() {
            if (released.compareAndSet(false, true)) {
                worker.release();
                admitted.release();
            }
        }
    }

    private static ApiError busy() {
        return new ApiError(429, "目前有其他居民正在使用语音识别，请稍后重录或打字提问");
    }
}
