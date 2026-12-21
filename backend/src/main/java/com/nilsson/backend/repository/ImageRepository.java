package com.nilsson.backend.repository;

import com.nilsson.backend.exception.ApplicationException;
import com.nilsson.backend.exception.ValidationException;
import com.nilsson.backend.model.ImageInfo;
import com.nilsson.backend.model.ImageSort;
import com.nilsson.backend.model.UpdateMetadataRequest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Repository for managing core image entities and their persistent state within the library.
 * <p>
 * This class serves as the primary data access layer for the {@code images} table. It handles
 * the registration of new files, tracking of file movements via cryptographic hashes, and
 * management of user-facing attributes such as ratings, "starred" status, and custom
 * metadata overrides. It also maintains the "missing" state for files that are indexed
 * but currently unreachable on disk.
 * <p>
 * Key Responsibilities:
 * <ul>
 *   <li><b>File Registration & Tracking:</b> Implements logic that uses file hashes to detect
 *   moved or renamed files, preserving metadata across path changes.</li>
 *   <li><b>State Management:</b> Persists and retrieves image ratings, starred status, and
 *   perceptual hashes (dHash) used for similarity detection.</li>
 *   <li><b>Custom Metadata:</b> Manages user-defined notes and prompt/model overrides
 *   that supplement or replace extracted technical metadata.</li>
 *   <li><b>Bulk Data Retrieval:</b> Provides an optimized method to fetch essential image information
 *   for a large list of file paths in a single query.</li>
 *   <li><b>Batch Operations:</b> Provides efficient batch deletion mechanisms to handle
 *   large-scale library reconciliation or folder removals.</li>
 *   <li><b>Pagination:</b> Supports efficient paginated retrieval of images for infinite scroll.</li>
 * </ul>
 */
@Repository
public class ImageRepository {

    private final JdbcClient jdbcClient;
    /** Not indexable, so it never takes a query away from the sort or path indexes. */
    private static final String COL_FILE_PATH = "file_path";
    private static final String PRESENT = " AND COALESCE(is_missing, 0) = 0";
    /** No further slash after the folder's own. SQLite counts characters, not Java chars. */
    private static final String DIRECT_CHILD = " AND instr(substr(file_path, length(?) + 2), '/') = 0";

    public ImageRepository(DataSource dataSource) {
        this.jdbcClient = JdbcClient.create(dataSource);
    }

    public Map<String, ImageInfo> getBulkImageInfo(List<String> paths) {
        if (paths == null || paths.isEmpty()) {
            return Collections.emptyMap();
        }

        String placeholders = String.join(",", Collections.nCopies(paths.size(), "?"));
        String sql = """
            SELECT
                i.file_path,
                i.rating,
                COALESCE(i.file_modified, i.last_scanned, 0) as modified,
                (SELECT value FROM image_metadata WHERE image_id = i.id AND key = 'Model' LIMIT 1) as model
            FROM images i
            WHERE i.file_path IN (""" + placeholders + ")";

        return jdbcClient.sql(sql)
                .params(paths)
                .query((rs, rowNum) -> new ImageInfo(
                        rs.getString(COL_FILE_PATH),
                        rs.getInt("rating"),
                        rs.getString("model"),
                        rs.getLong("modified")
                ))
                .list()
                .stream()
                .collect(Collectors.toMap(ImageInfo::path, info -> info));
    }

    /**
     * Retrieves a paginated list of image paths for a specific folder, optionally including subfolders.
     *
     * @param folderPath The absolute path of the root folder to search.
     * @param recursive  If true, includes images from all subdirectories.
     * @param pageable   The pagination information (page number and size).
     * @param sort       The sort order.
     * @return A {@link Page} containing the list of file paths for the requested chunk.
     */
    public Page<String> findPathsByFolder(String folderPath, boolean recursive, Pageable pageable, ImageSort sort) {
        String folder = folderPath.replace("\\", "/");
        if (folder.endsWith("/")) {
            folder = folder.substring(0, folder.length() - 1); // drive and filesystem roots
        }

        // A range rather than LIKE, so that no character in a folder name is a wildcard.
        // '0' is the character after '/'.
        List<Object> params = new ArrayList<>(List.of(folder + "/", folder + "0"));

        Long total = jdbcClient.sql("SELECT COUNT(*) FROM images WHERE file_path >= ? AND file_path < ?" + PRESENT
                        + (recursive ? "" : DIRECT_CHILD))
                .params(recursive ? params : append(params, folder))
                .query(Long.class)
                .single();

        // The + keeps the range off the file_path index, so the sort index serves ORDER BY.
        String querySql = "SELECT file_path FROM images WHERE +file_path >= ? AND +file_path < ?" + PRESENT
                + (recursive ? "" : DIRECT_CHILD) + " ORDER BY " + sort.orderBy() + " LIMIT ? OFFSET ?";
        List<Object> pageParams = recursive ? params : append(params, folder);

        List<String> paths = jdbcClient.sql(querySql)
                .params(append(pageParams, pageable.getPageSize(), pageable.getOffset()))
                .query(String.class)
                .list();

        return new PageImpl<>(paths, pageable, total);
    }

    private static List<Object> append(List<Object> params, Object... more) {
        List<Object> all = new ArrayList<>(params);
        Collections.addAll(all, more);
        return all;
    }

    public int getIdByPath(String path) {
        if (path == null || path.isBlank()) {
            throw new ValidationException("Path cannot be empty for ID retrieval.");
        }
        return jdbcClient.sql("SELECT id FROM images WHERE file_path = ?")
                .param(path)
                .query(Integer.class)
                .optional()
                .orElse(-1);
    }

    public List<String> findPathsByHash(String hash) {
        if (hash == null || hash.isBlank()) {
            throw new ValidationException("Hash cannot be empty for path lookup.");
        }
        return jdbcClient.sql("SELECT file_path FROM images WHERE file_hash = ?")
                .param(hash)
                .query(String.class)
                .list();
    }

    @Transactional
    public void updatePath(String oldPath, String newPath) {
        if (oldPath == null || oldPath.isBlank() || newPath == null || newPath.isBlank()) {
            throw new ValidationException("Both old and new paths are required for update.");
        }
        jdbcClient.sql("UPDATE images SET file_path = ?, is_missing = 0 WHERE file_path = ?")
                .param(newPath)
                .param(oldPath)
                .update();
    }

    @Transactional
    public int getOrCreateId(String path, String hash) {
        if (path == null || path.isBlank() || hash == null || hash.isBlank()) {
            throw new ValidationException("Path and hash are required for registration.");
        }

        jdbcClient.sql("INSERT OR IGNORE INTO images(file_path, file_hash, last_scanned, is_missing) VALUES(?, ?, ?, 0)")
                .param(path)
                .param(hash)
                .param(System.currentTimeMillis())
                .update();

        return jdbcClient.sql("SELECT id FROM images WHERE file_path = ?")
                .param(path)
                .query(Integer.class)
                .optional()
                .orElseThrow(() -> new ApplicationException("System failed to retrieve ID for registered path: " + path));
    }

    @Transactional
    public void deleteByPath(String path) {
        if (path == null || path.isBlank()) {
            throw new ValidationException("Path is required for deletion.");
        }
        jdbcClient.sql("DELETE FROM metadata_fts WHERE rowid IN (SELECT id FROM images WHERE file_path = ?)")
                .param(path)
                .update();
        jdbcClient.sql("DELETE FROM images WHERE file_path = ?")
                .param(path)
                .update();
    }

    @Transactional
    public void deleteByPaths(List<String> paths) {
        if (paths == null || paths.isEmpty()) {
            return;
        }
        int batchSize = 500;
        for (int i = 0; i < paths.size(); i += batchSize) {
            List<String> batch = paths.subList(i, Math.min(i + batchSize, paths.size()));
            String placeholders = batch.stream().map(p -> "?").collect(Collectors.joining(","));
            // The search table has no foreign key, so its rows go first, while the ids still resolve.
            jdbcClient.sql("DELETE FROM metadata_fts WHERE rowid IN "
                            + "(SELECT id FROM images WHERE file_path IN (" + placeholders + "))")
                    .params(batch)
                    .update();
            String sql = "DELETE FROM images WHERE file_path IN (" + placeholders + ")";
            jdbcClient.sql(sql)
                    .params(batch)
                    .update();
        }
    }

    /** A row and whether its file was gone when last looked at. */
    public record TrackedFile(int id, String path, boolean missing) {
    }

    /** Pages by id (primary key), so that a caller may update rows between pages. */
    public List<TrackedFile> findTrackedFiles(int afterId, int limit) {
        return jdbcClient.sql("SELECT id, file_path, COALESCE(is_missing, 0) AS missing FROM images "
                        + "WHERE id > ? ORDER BY id LIMIT ?")
                .param(afterId)
                .param(limit)
                .query((rs, rowNum) -> new TrackedFile(rs.getInt("id"), rs.getString(COL_FILE_PATH),
                        rs.getBoolean("missing")))
                .list();
    }

    @Transactional
    public void updateHash(String path, String hash) {
        jdbcClient.sql("UPDATE images SET file_hash = ? WHERE file_path = ?")
                .param(hash)
                .param(path)
                .update();
    }

    /** An image row's id and stored path. */
    public record ImagePath(int id, String path) {
    }

    /** A file's modified time (epoch milliseconds) and size in bytes; null until recorded. */
    public record FileStats(Long modified, Long size) {
    }

    public FileStats getFileStats(String path) {
        return jdbcClient.sql("SELECT file_modified, file_size FROM images WHERE file_path = ?")
                .param(path)
                .query((rs, rowNum) -> new FileStats(
                        rs.getObject("file_modified") == null ? null : rs.getLong("file_modified"),
                        rs.getObject("file_size") == null ? null : rs.getLong("file_size")))
                .optional()
                .orElse(new FileStats(null, null));
    }

    @Transactional
    public void updateFileStats(String path, long modified, long size) {
        jdbcClient.sql("UPDATE images SET file_modified = ?, file_size = ? WHERE file_path = ?")
                .param(modified)
                .param(size)
                .param(path)
                .update();
    }

    /** Pages by id (primary key), so rows that stay unfilled are not returned twice. */
    public List<ImagePath> findWithoutFileStats(int afterId, int limit) {
        return jdbcClient.sql("SELECT id, file_path FROM images WHERE id > ? "
                        + "AND (file_modified IS NULL OR file_size IS NULL) ORDER BY id LIMIT ?")
                .param(afterId)
                .param(limit)
                .query((rs, rowNum) -> new ImagePath(rs.getInt("id"), rs.getString(COL_FILE_PATH)))
                .list();
    }

    public int getRating(String path) {
        if (path == null || path.isBlank()) {
            return 0;
        }
        return jdbcClient.sql("SELECT rating FROM images WHERE file_path = ?")
                .param(path)
                .query(Integer.class)
                .optional()
                .orElse(0);
    }

    @Transactional
    public void setRating(int id, int rating) {
        if (id <= 0) {
            throw new ValidationException("Invalid image ID provided for rating update.");
        }
        jdbcClient.sql("UPDATE images SET rating = ?, is_starred = ? WHERE id = ?")
                .param(rating)
                .param(rating > 0)
                .param(id)
                .update();
    }

    public List<String> getStarredPaths() {
        return jdbcClient.sql("SELECT file_path FROM images WHERE is_starred = 1")
                .query(String.class)
                .list();
    }

    @Transactional
    public void setMissing(String path, boolean missing) {
        jdbcClient.sql("UPDATE images SET is_missing = ? WHERE file_path = ?")
                .param(missing)
                .param(path)
                .update();
    }

    public boolean isMissing(String path) {
        return jdbcClient.sql("SELECT is_missing FROM images WHERE file_path = ?")
                .param(path)
                .query(Boolean.class)
                .optional()
                .orElse(false);
    }

    public Long getDHash(String path) {
        return jdbcClient.sql("SELECT dhash FROM images WHERE file_path = ?")
                .param(path)
                .query(Long.class)
                .optional()
                .orElse(null);
    }

    @Transactional
    public void updateCustomMetadata(int id, UpdateMetadataRequest request) {
        if (id <= 0) {
            throw new ValidationException("Invalid image ID provided for metadata update.");
        }
        jdbcClient.sql("UPDATE images SET user_notes = ?, custom_prompt = ?, custom_negative_prompt = ?, custom_model = ? WHERE id = ?")
                .param(request.userNotes())
                .param(request.customPrompt())
                .param(request.customNegativePrompt())
                .param(request.customModel())
                .param(id)
                .update();
    }
}
