package com.nilsson.backend.repository;

import com.nilsson.backend.exception.ValidationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.util.HashSet;
import java.util.Set;

/**
 * Repository for managing user-defined tags associated with images.
 * <p>
 * This class provides persistent storage operations for the many-to-many relationship between images
 * and tags. It utilizes the {@code image_tags} table to store unique tag strings per image ID.
 * Tags are used to augment the searchability of images beyond their embedded technical metadata
 * and are integrated into the SQLite FTS5 search index.
 * <p>
 * Key Responsibilities:
 * <ul>
 *   <li><b>Tag Association:</b> Persists new tags for an image, skipping pairs that already exist
 *   to prevent duplicate entries for the same image-tag pair.</li>
 *   <li><b>Tag Removal:</b> Deletes specific tag associations, allowing users to refine their
 *   image organization.</li>
 *   <li><b>Retrieval:</b> Fetches the complete set of tags for a specific image ID, returning
 *   them as a {@link Set} for efficient membership checks.</li>
 * </ul>
 */
@Repository
public class TagRepository {

    private final JdbcClient jdbcClient;

    public TagRepository(DataSource dataSource) {
        this.jdbcClient = JdbcClient.create(dataSource);
    }

    public void addTag(int imageId, String tag) {
        if (imageId <= 0) {
            throw new ValidationException("Invalid image ID provided for adding a tag.");
        }
        if (tag == null || tag.isBlank()) {
            throw new ValidationException("Tag content cannot be empty.");
        }

        // The table has no unique constraint, so OR IGNORE would ignore nothing. Uses idx_tags_text.
        jdbcClient.sql("INSERT INTO image_tags(image_id, tag) SELECT ?, ? "
                        + "WHERE NOT EXISTS (SELECT 1 FROM image_tags WHERE image_id = ? AND tag = ?)")
                .params(imageId, tag, imageId, tag)
                .update();
    }

    public void removeTag(int imageId, String tag) {
        if (imageId <= 0) {
            throw new ValidationException("Invalid image ID provided for removing a tag.");
        }
        if (tag == null || tag.isBlank()) {
            throw new ValidationException("Tag content cannot be empty for removal.");
        }

        jdbcClient.sql("DELETE FROM image_tags WHERE image_id = ? AND tag = ?")
                .param(imageId)
                .param(tag)
                .update();
    }

    public Set<String> getTags(int imageId) {
        if (imageId <= 0) {
            throw new ValidationException("Invalid image ID provided for tag retrieval.");
        }

        return new HashSet<>(jdbcClient.sql("SELECT tag FROM image_tags WHERE image_id = ?")
                .param(imageId)
                .query(String.class)
                .list());
    }
}