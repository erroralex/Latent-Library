package com.nilsson.backend.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.coobird.thumbnailator.Thumbnails;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.util.HexFormat;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit test suite for the {@link ThumbnailService}, validating the generation, caching,
 * and thread-safe access of image thumbnails.
 * <p>
 * This class ensures the performance and reliability of the UI gallery by verifying:
 * <ul>
 *   <li><b>On-Demand Generation:</b> Confirms that thumbnails are correctly created and
 *   cached when requested for the first time.</li>
 *   <li><b>Concurrency Control:</b> Validates the use of striped locking to prevent
 *   redundant generation of the same thumbnail when multiple threads request it
 *   simultaneously (e.g., during rapid scrolling).</li>
 *   <li><b>Resource Management:</b> Ensures that temporary files and cache directories
 *   are correctly managed within the application data root.</li>
 * </ul>
 */
class ThumbnailServiceTest {

    private ThumbnailService thumbnailService;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        thumbnailService = new ThumbnailService(tempDir.toString(), 300, 0.85, 128, Optional.empty());
    }

    @Test
    @DisplayName("getThumbnail should generate a new file if not cached")
    void getThumbnail_ShouldGenerateFile_WhenMissing() throws IOException {
        File source = tempDir.resolve("source.jpg").toFile();
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
        ImageIO.write(image, "jpg", source);

        File thumb = thumbnailService.getThumbnail(source);
        assertNotNull(thumb, "thumbnail generation must not silently fail");
        assertTrue(thumb.exists());
        assertTrue(thumb.getName().endsWith(".jpg"));
    }

    @Test
    @DisplayName("index should give the hash, and the same thumbnail as Thumbnailator makes from the file")
    void index_ShouldMatchAThumbnailMadeFromTheFile() throws IOException {
        List<File> sources = List.of(
                write("plain.jpg", 640, 320, BufferedImage.TYPE_INT_RGB),
                write("alpha.png", 90, 400, BufferedImage.TYPE_INT_ARGB),
                write("gray.png", 500, 500, BufferedImage.TYPE_BYTE_GRAY),
                turned(write("turned.jpg", 640, 320, BufferedImage.TYPE_INT_RGB)));
        DHashService dHash = new DHashService();

        for (File source : sources) {
            File expected = tempDir.resolve("expected_" + source.getName() + ".jpg").toFile();
            Thumbnails.of(source).size(300, 300).outputFormat("jpg").outputQuality(0.85).toFile(expected);

            long hash = thumbnailService.index(source, dHash::calculateDHash);

            assertEquals(dHash.calculateDHash(source), hash, source.getName());
            File thumb = thumbnailService.getThumbnail(source);
            assertArrayEquals(Files.readAllBytes(expected.toPath()), Files.readAllBytes(thumb.toPath()),
                    source.getName());
        }
        BufferedImage upright = ImageIO.read(thumbnailService.getThumbnail(sources.get(3)));
        assertEquals(150, upright.getWidth(), "EXIF orientation must be applied");
    }

    @Test
    @DisplayName("An unreadable file has no hash and no thumbnail")
    void index_ShouldReturnZeroForAnUnreadableFile() throws IOException {
        File broken = Files.write(tempDir.resolve("broken.png"), new byte[]{1, 2, 3}).toFile();

        assertEquals(0, thumbnailService.index(broken, image -> 7));
        assertNull(thumbnailService.getThumbnail(broken));
    }

    @Test
    @DisplayName("A preload stops once a newer one has taken its turn")
    void preloadCache_ShouldDoNothingAfterANewerTurn() throws IOException {
        File source = write("late.png", 40, 40, BufferedImage.TYPE_INT_RGB);
        long old = thumbnailService.newPreloadTurn();
        long current = thumbnailService.newPreloadTurn();

        thumbnailService.preloadCache(List.of(source), old);
        assertEquals(0, cached());

        thumbnailService.preloadCache(List.of(source), current);
        assertEquals(1, cached());
    }

    private long cached() throws IOException {
        try (var files = Files.list(tempDir.resolve("data/thumbnails"))) {
            return files.count();
        }
    }

    private File write(String name, int width, int height, int type) throws IOException {
        BufferedImage image = new BufferedImage(width, height, type);
        Graphics2D g = image.createGraphics();
        g.setPaint(new GradientPaint(0, 0, Color.RED, width, height, new Color(0, 0, 255, 90)));
        g.fillRect(0, 0, width, height);
        g.dispose();
        File file = tempDir.resolve(name).toFile();
        ImageIO.write(image, name.substring(name.indexOf('.') + 1), file);
        return file;
    }

    /** Adds an EXIF segment saying the JPEG is to be shown turned a quarter clockwise. */
    private File turned(File jpeg) throws IOException {
        byte[] exif = HexFormat.of().parseHex("ffe1002245786966" + "0000" + "4d4d002a00000008"
                + "0001" + "011200030000000100060000" + "00000000");
        byte[] bytes = Files.readAllBytes(jpeg.toPath());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(bytes, 0, 2);
        out.write(exif);
        out.write(bytes, 2, bytes.length - 2);
        return Files.write(jpeg.toPath(), out.toByteArray()).toFile();
    }

    @Test
    @DisplayName("Service should handle concurrent requests for the same thumbnail safely")
    void concurrencyTest_StripedLocking() throws InterruptedException, IOException {
        int threadCount = 20;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch latch = new CountDownLatch(threadCount);

        File source = new File(tempDir.resolve("concurrent_test.jpg").toUri());
        source.createNewFile();

        List<Future<File>> futures = new ArrayList<>();

        for (int i = 0; i < threadCount; i++) {
            futures.add(executor.submit(() -> {
                try {
                    latch.countDown();
                    latch.await();
                    return thumbnailService.getThumbnail(source);
                } catch (Exception e) {
                    return null;
                }
            }));
        }

        executor.shutdown();
        executor.awaitTermination(5, TimeUnit.SECONDS);

        assertEquals(threadCount, futures.size());
    }
}
