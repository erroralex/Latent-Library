package com.nilsson.backend.service;

import com.nilsson.backend.exception.ApplicationException;
import net.coobird.thumbnailator.Thumbnails;
import net.coobird.thumbnailator.util.exif.ExifFilterUtils;
import net.coobird.thumbnailator.util.exif.Orientation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.ToLongFunction;
import java.util.stream.IntStream;

/**
 * Service for generating, caching, and retrieving image thumbnails with resource-aware concurrency.
 * <p>
 * This service manages the lifecycle of image thumbnails, providing high-performance generation
 * on the calling thread, throttled by a semaphore. It implements
 * a striped locking mechanism to prevent redundant generation of the same thumbnail and
 * utilizes an atomic write pattern (temp file + move) to ensure cache integrity.
 * <p>
 * Key Responsibilities:
 * <ul>
 * <li><b>On-Demand Generation:</b> Creates thumbnails for images as they are requested by the UI.</li>
 * <li><b>Proactive Caching:</b> Pre-generates thumbnails for batches of images during folder indexing.</li>
 * <li><b>Concurrency Control:</b> Limits simultaneous CPU-intensive resizing operations to maintain system responsiveness.
 * The number of permits is configurable via {@code app.thumbnails.cpu-permits}.</li>
 * <li><b>Request Deduplication:</b> Ensures that multiple requests for the same thumbnail generate it once.</li>
 * <li><b>Persistent Storage:</b> Manages a local disk cache for generated thumbnails, using SHA-256 hashes for unique identification.</li>
 * </ul>
 */
@Service
public class ThumbnailService {

    private static final Logger logger = LoggerFactory.getLogger(ThumbnailService.class);
    private static final String THUMBNAIL_DIR = "data/thumbnails";

    private final int thumbnailSize;
    private final double outputQuality;
    private final ReentrantLock[] locks;
    private final Semaphore cpuPermits;
    private final Path thumbnailCacheDir;

    private final int preloadStep;
    private final AtomicLong preloadTurn = new AtomicLong();
    private final ExecutorService preloadExecutor = Executors.newVirtualThreadPerTaskExecutor();

    public ThumbnailService(@Value("${app.data.dir:.}") String appDataDir,
                            @Value("${app.thumbnails.size:300}") int thumbnailSize,
                            @Value("${app.thumbnails.quality:0.85}") double outputQuality,
                            @Value("${app.thumbnails.stripe-count:128}") int stripeCount,
                            @Value("${app.thumbnails.cpu-permits:#{null}}") Optional<Integer> cpuPermitsOpt) {

        this.thumbnailSize = thumbnailSize;
        this.outputQuality = outputQuality;
        this.thumbnailCacheDir = Paths.get(appDataDir).resolve(THUMBNAIL_DIR).toAbsolutePath().normalize();

        try {
            if (!Files.exists(thumbnailCacheDir)) {
                Files.createDirectories(thumbnailCacheDir);
            }
        } catch (IOException e) {
            throw new ApplicationException("Failed to initialize thumbnail cache directory", e);
        }

        this.locks = IntStream.range(0, stripeCount)
                .mapToObj(i -> new ReentrantLock())
                .toArray(ReentrantLock[]::new);

        int defaultPermits = Math.max(2, Runtime.getRuntime().availableProcessors() - 2);
        this.preloadStep = cpuPermitsOpt.orElse(defaultPermits);
        this.cpuPermits = new Semaphore(preloadStep);
    }

    /** The cached thumbnail, generated on the calling thread if missing. Null if it cannot be. */
    public File getThumbnail(File sourceFile) {
        if (sourceFile == null || !sourceFile.exists()) return null;

        String hash = cacheKey(sourceFile);
        File thumbnailFile = cacheFile(hash);
        if (isCached(thumbnailFile)) {
            return thumbnailFile;
        }

        ReentrantLock lock = getLock(hash);
        try {
            // No timeout: waiting for a turn is not a failure.
            lock.lockInterruptibly();
            try {
                if (isCached(thumbnailFile)) return thumbnailFile;
                cpuPermits.acquire();
                try {
                    return ImageDecoder.decode(sourceFile, decoded -> write(decoded, thumbnailFile, hash));
                } finally {
                    cpuPermits.release();
                }
            } finally {
                lock.unlock();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException e) {
            warn(sourceFile, e);
        }
        return null;
    }

    /**
     * Decodes the file once, for both the returned hash and its thumbnail (made if missing).
     * Returns 0 if the file cannot be decoded.
     */
    public long index(File sourceFile, ToLongFunction<BufferedImage> hasher) {
        String hash = cacheKey(sourceFile);
        File thumbnailFile = cacheFile(hash);
        ReentrantLock lock = getLock(hash);
        lock.lock();
        try {
            return ImageDecoder.decode(sourceFile, decoded -> {
                long result = hasher.applyAsLong(decoded.image());
                if (!isCached(thumbnailFile)) {
                    try {
                        write(decoded, thumbnailFile, hash);
                    } catch (IOException | RuntimeException e) {
                        warn(sourceFile, e); // the hash is still good
                    }
                }
                return result;
            });
        } catch (IOException | RuntimeException e) {
            warn(sourceFile, e);
            return 0;
        } finally {
            lock.unlock();
        }
    }

    /** Makes any preload that is running stop, and returns the turn for the next one. */
    public long newPreloadTurn() {
        return preloadTurn.incrementAndGet();
    }

    /**
     * Makes the missing thumbnails a few at a time, so that a newer folder can take over.
     * Blocks until done or until {@code turn} is no longer the newest.
     */
    public void preloadCache(List<File> files, long turn) {
        for (int i = 0; i < files.size() && preloadTurn.get() == turn; i += preloadStep) {
            List<Callable<File>> chunk = files.subList(i, Math.min(i + preloadStep, files.size())).stream()
                    .map(file -> (Callable<File>) () -> getThumbnail(file))
                    .toList();
            try {
                preloadExecutor.invokeAll(chunk);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private String cacheKey(File sourceFile) {
        return computeHash(sourceFile.getAbsolutePath() + "_" + sourceFile.lastModified());
    }

    private File cacheFile(String hash) {
        return thumbnailCacheDir.resolve(hash + ".jpg").toFile();
    }

    private static boolean isCached(File thumbnailFile) {
        return thumbnailFile.exists() && thumbnailFile.length() > 0;
    }

    /** A failure is invisible to the caller (the full image is shown), so it is logged here. */
    private void warn(File sourceFile, Exception e) {
        if (logger.isWarnEnabled()) {
            logger.warn("Thumbnail generation failed for {}: {}", sourceFile.getAbsolutePath(), e.toString());
        }
    }

    private ReentrantLock getLock(String key) {
        int index = (key.hashCode() & 0x7FFFFFFF) % locks.length;
        return locks[index];
    }

    private File write(ImageDecoder.Decoded decoded, File destination, String hash) throws IOException {
        // Thumbnailator's FileImageSink appends the output format's extension whenever the
        // destination's own extension doesn't match it (net.coobird.thumbnailator.tasks.io.
        // FileImageSink#write). ".tmp" never matches "jpg", so a plain "<hash>.tmp" target
        // silently became "<hash>.tmp.jpg" on disk and the move below always threw
        // NoSuchFileException. Giving the temp file a ".jpg" extension up front satisfies that
        // check so Thumbnailator writes to the exact path we move from.
        Path tempFile = thumbnailCacheDir.resolve(hash + ".tmp.jpg");
        try {
            Thumbnails.Builder<BufferedImage> builder = Thumbnails.of(decoded.image())
                    .size(thumbnailSize, thumbnailSize)
                    .outputFormat("jpg")
                    .outputQuality(outputQuality);
            // Thumbnailator reads the orientation of a file, not of a decoded image. The box is
            // square, so turning after resizing gives the same size.
            Orientation orientation = decoded.orientation();
            if (orientation != null && orientation != Orientation.TOP_LEFT) {
                builder.addFilter(ExifFilterUtils.getFilterForOrientation(orientation));
            }
            builder.toFile(tempFile.toFile());

            Files.move(tempFile, destination.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return destination;
        } catch (Exception e) {
            Files.deleteIfExists(tempFile);
            throw e;
        }
    }

    private String computeHash(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new ApplicationException("Critical Failure: SHA-256 algorithm not found", e);
        }
    }
}