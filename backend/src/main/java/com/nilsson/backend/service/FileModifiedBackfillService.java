package com.nilsson.backend.service;

import com.nilsson.backend.repository.ImageRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Fills the file modified time of images indexed before it was stored. Never deletes rows:
 * a file that cannot be read (for example on a disconnected drive) is retried at the next start.
 */
@Service
public class FileModifiedBackfillService {

    private static final Logger log = LoggerFactory.getLogger(FileModifiedBackfillService.class);
    private static final int BATCH_SIZE = 500;

    private final ImageRepository imageRepository;
    private final PathService pathService;
    private final int batchSize;

    @Autowired
    public FileModifiedBackfillService(ImageRepository imageRepository, PathService pathService) {
        this(imageRepository, pathService, BATCH_SIZE);
    }

    FileModifiedBackfillService(ImageRepository imageRepository, PathService pathService, int batchSize) {
        this.imageRepository = imageRepository;
        this.pathService = pathService;
        this.batchSize = batchSize;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        Thread.ofVirtual().name("file-modified-backfill").start(() -> {
            try {
                backfill();
            } catch (Exception e) {
                log.warn("Backfill of file modified times stopped, will retry at next start", e);
            }
        });
    }

    public void backfill() {
        int filled = 0;
        int skipped = 0;
        int lastId = 0;
        List<ImageRepository.ImagePath> batch;

        while (!(batch = imageRepository.findWithoutFileModified(lastId, batchSize)).isEmpty()) {
            for (ImageRepository.ImagePath image : batch) {
                lastId = image.id();
                long modified = readModified(image.path());
                if (modified > 0) {
                    imageRepository.updateFileModified(image.path(), modified);
                    filled++;
                } else {
                    skipped++;
                }
            }
        }

        if (filled > 0 || skipped > 0) {
            log.info("Backfill of file modified times finished. Filled: {}, unreadable: {}", filled, skipped);
        }
    }

    private long readModified(String path) {
        try {
            return pathService.resolve(path).lastModified();
        } catch (Exception e) {
            log.warn("Could not read modified time of {}: {}", path, e.getMessage());
            return 0;
        }
    }
}
