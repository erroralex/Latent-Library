package com.nilsson.backend.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;

class ImageDecoderTest {

    private static final long MEGABYTE = 1024L * 1024;

    @Test
    void budgetRefusesMoreThanItsWholeSize() throws InterruptedException {
        assertNull(new MemoryBudget(10 * MEGABYTE).reserve(11 * MEGABYTE));
    }

    @Test
    void budgetMakesTheNextReservationWait() throws Exception {
        MemoryBudget budget = new MemoryBudget(10 * MEGABYTE);
        MemoryBudget.Reservation first = budget.reserve(6 * MEGABYTE);

        CompletableFuture<Void> second = CompletableFuture.runAsync(() -> {
            try {
                budget.reserve(6 * MEGABYTE).close();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        assertThrows(TimeoutException.class, () -> second.get(200, TimeUnit.MILLISECONDS));
        first.close();
        second.get(5, TimeUnit.SECONDS);
    }

    @Test
    void refusesAnImageOverTheBudgetWithoutReadingIt(@TempDir Path dir) throws IOException {
        File large = dir.resolve("large.png").toFile();
        ImageIO.write(new BufferedImage(600, 600, BufferedImage.TYPE_INT_RGB), "png", large);

        IOException error = assertThrows(IOException.class,
                () -> ImageDecoder.decode(large, new MemoryBudget(MEGABYTE), decoded -> fail("decoded")));

        assertTrue(error.getMessage().contains("too large"));
    }
}
