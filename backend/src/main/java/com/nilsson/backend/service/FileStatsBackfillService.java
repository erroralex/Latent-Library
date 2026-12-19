package com.nilsson.backend.service;

import com.nilsson.backend.exception.ValidationException;
import com.nilsson.backend.repository.ImageRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.io.File;
import java.util.List;

/**
 * Fills the modified time and size of images indexed before they were stored. Never deletes rows:
 * a file that cannot be read (for example on a disconnected drive) is retried at the next start.
 */
@Service
public class FileStatsBackfillService {

    private static final Logger log = LoggerFactory.getLogger(FileStatsBackfillService.class);
    private static final int BATCH_SIZE = 500;

    private final ImageRepository imageRepository;
    private final PathService pathService;
    private final int batchSize;

    @Autowired
    public FileStatsBackfillService(ImageRepository imageRepository, PathService pathService) {
        this(imageRepository, pathService, BATCH_SIZE);
    }

    FileStatsBackfillService(ImageRepository imageRepository, PathService pathService, int batchSize) {
        this.imageRepository = imageRepository;
        this.pathService = pathService;
        this.batchSize = batchSize;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        Thread.ofVirtual().name("file-stats-backfill").start(() -> {
            try {
                backfill();
            } catch (Exception e) {
                log.warn("Backfill of file dates and sizes stopped, will retry at next start", e);
            }
        });
    }

    public void backfill() {
        int filled = 0;
        int skipped = 0;
        int lastId = 0;
        List<ImageRepository.ImagePath> batch;

        while (!(batch = imageRepository.findWithoutFileStats(lastId, batchSize)).isEmpty()) {
            for (ImageRepository.ImagePath image : batch) {
                lastId = image.id();
                if (fill(image.path())) {
                    filled++;
                } else {
                    skipped++;
                }
            }
        }

        if (filled > 0 || skipped > 0) {
            log.info("Backfill of file dates and sizes finished. Filled: {}, unreadable: {}", filled, skipped);
        }
    }

    private boolean fill(String path) {
        try {
            File file = pathService.resolve(path);
            long modified = file.lastModified();
            if (modified <= 0) {
                log.warn("Could not read file stats of {}", path);
                return false;
            }
            imageRepository.updateFileStats(path, modified, file.length());
            return true;
        } catch (ValidationException e) {
            log.warn("Could not read file stats of {}: {}", path, e.getMessage());
            return false;
        }
    }
}
