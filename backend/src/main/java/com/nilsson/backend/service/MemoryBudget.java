package com.nilsson.backend.service;

import java.util.concurrent.Semaphore;

/**
 * Megabytes shared by everything that holds decoded images, so that several large images are
 * not in memory at once.
 */
final class MemoryBudget {

    private static final long MEGABYTE = 1024L * 1024;

    private final int limit;
    /** Fair, so that a large request is not passed over for ever by small ones. */
    private final Semaphore free;

    MemoryBudget(long limitBytes) {
        this.limit = (int) Math.clamp(limitBytes / MEGABYTE, 1, Integer.MAX_VALUE);
        this.free = new Semaphore(limit, true);
    }

    /** Waits until {@code bytes} fit beside the other reservations. Null if they never can. */
    Reservation reserve(long bytes) throws InterruptedException {
        long megabytes = Math.max(1, (bytes + MEGABYTE - 1) / MEGABYTE);
        if (megabytes > limit) return null;
        free.acquire((int) megabytes);
        return () -> free.release((int) megabytes);
    }

    interface Reservation extends AutoCloseable {
        @Override
        void close();
    }
}
