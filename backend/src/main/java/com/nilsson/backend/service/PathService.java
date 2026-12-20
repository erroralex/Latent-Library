package com.nilsson.backend.service;

import com.nilsson.backend.exception.ValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.io.File;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/**
 * Utility service for path normalization and resolution in a local-first environment.
 * <p>
 * This service provides a centralized mechanism for handling file system paths across the application.
 * It ensures that paths are consistently formatted (e.g., using forward slashes) and correctly
 * resolved regardless of the host operating system. Designed for a local file browser context,
 * it allows for navigation across the entire accessible file system.
 * <p>
 * Key Responsibilities:
 * <ul>
 *   <li><b>Path Normalization:</b> Converts OS-specific path separators into a consistent,
 *   web-friendly forward-slash format to prevent database inconsistencies.</li>
 *   <li><b>Safe Resolution:</b> Resolves string-based paths into {@link File} objects,
 *   providing robust error handling for malformed or illegal path segments.</li>
 *   <li><b>Absolute Path Generation:</b> Provides a reliable way to obtain normalized absolute
 *   paths for persistent storage and cross-service communication.</li>
 * </ul>
 */
@Service
public class PathService {

    private static final Logger logger = LoggerFactory.getLogger(PathService.class);

    public PathService() {
        logger.info("PathService initialized in open (local file browser) mode.");
    }

    public File resolve(String pathString) {
        if (pathString == null || pathString.isBlank()) {
            throw new ValidationException("Path cannot be null or empty.");
        }
        try {
            return Path.of(pathString).normalize().toFile();
        } catch (InvalidPathException e) {
            logger.error("Invalid path string provided: {}", pathString, e);
            throw new ValidationException("The provided path is malformed or invalid: " + pathString);
        }
    }

    public String getNormalizedAbsolutePath(File file) {
        if (file == null) {
            return null;
        }
        try {
            return file.toPath().normalize().toAbsolutePath().toString().replace("\\", "/");
        } catch (Exception e) {
            logger.error("Failed to normalize file path: {}", file.getName(), e);
            return file.getAbsolutePath().replace("\\", "/");
        }
    }

    /** Whether a normalized path is one of the excluded folders or lies inside one. */
    public static boolean isExcluded(String path, List<String> excludedFolders) {
        for (String excluded : excludedFolders) {
            String folder = excluded.replace("\\", "/");
            if (folder.endsWith("/")) {
                folder = folder.substring(0, folder.length() - 1);
            }
            if (path.equals(folder) || path.startsWith(folder + "/")) {
                return true;
            }
        }
        return false;
    }
}
