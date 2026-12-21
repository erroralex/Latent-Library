package com.nilsson.backend.repository;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Per image metadata lookups run once for every row of a search or folder page. Without an
 * index on {@code image_metadata(image_id, key)} each one scans the whole table, which made a
 * search on 5,000 images take about 1.8 s instead of 39 ms.
 */
class MetadataIndexMigrationTest {

    private static final String INDEX = "idx_image_metadata_image_key";

    private JdbcClient jdbc;

    @BeforeEach
    void setUp(@TempDir Path tempDir) {
        DataSource dataSource = new DriverManagerDataSource("jdbc:sqlite:" + tempDir.resolve("meta.db"));
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        jdbc = JdbcClient.create(dataSource);
    }

    @Test
    @DisplayName("Looking up one metadata key of an image uses the index")
    void keyLookupUsesIndex() {
        assertUsesIndex("SELECT value FROM image_metadata WHERE image_id = 1 AND key = 'Model' LIMIT 1");
    }

    @Test
    @DisplayName("Reading or deleting all metadata of an image uses the index")
    void imageLookupUsesIndex() {
        assertUsesIndex("SELECT key, value FROM image_metadata WHERE image_id = 1");
        assertUsesIndex("DELETE FROM image_metadata WHERE image_id = 1");
    }

    @Test
    @DisplayName("The listing's per row model subquery uses the index")
    void listingSubqueryUsesIndex() {
        assertUsesIndex("""
                SELECT i.file_path,
                       (SELECT value FROM image_metadata WHERE image_id = i.id AND key = 'Model' LIMIT 1)
                FROM images i LIMIT 100""");
    }

    private void assertUsesIndex(String sql) {
        List<String> plan = jdbc.sql("EXPLAIN QUERY PLAN " + sql)
                .query((rs, n) -> rs.getString("detail"))
                .list();
        assertTrue(plan.stream().anyMatch(d -> d.contains(INDEX)), () -> "no index in plan: " + plan);
        assertFalse(plan.stream().anyMatch(d -> d.matches("SCAN image_metadata\\b.*") && !d.contains("INDEX")),
                () -> "full table scan in plan: " + plan);
    }
}
