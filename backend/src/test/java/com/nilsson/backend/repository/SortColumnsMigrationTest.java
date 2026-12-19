package com.nilsson.backend.repository;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Upgrades a populated V2 database with the real migrations.
 */
class SortColumnsMigrationTest {

    @Test
    @DisplayName("Upgrading keeps existing rows, leaves the new date and size empty and derives file_name")
    void upgradeFromV2(@TempDir Path tempDir) {
        DataSource dataSource = new DriverManagerDataSource("jdbc:sqlite:" + tempDir.resolve("v2.db"));
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").target("2").load().migrate();

        JdbcClient jdbc = JdbcClient.create(dataSource);
        jdbc.sql("INSERT INTO images(file_path, last_scanned) VALUES ('C:/a b/sub/My Cat.png', 5), ('bare.png', 6)")
                .update();

        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();

        assertEquals("My Cat.png", nameOf(jdbc, "C:/a b/sub/My Cat.png"));
        assertEquals("bare.png", nameOf(jdbc, "bare.png"));
        assertNull(jdbc.sql("SELECT MAX(file_modified) FROM images").query(Long.class).optional().orElse(null));

        assertNull(jdbc.sql("SELECT MAX(file_size) FROM images").query(Long.class).optional().orElse(null));

        jdbc.sql("UPDATE images SET file_path = 'C:/other/Renamed.png' WHERE file_path = 'bare.png'").update();
        assertEquals("Renamed.png", nameOf(jdbc, "C:/other/Renamed.png"));
    }

    private String nameOf(JdbcClient jdbc, String path) {
        return jdbc.sql("SELECT file_name FROM images WHERE file_path = ?").param(path).query(String.class).single();
    }
}
