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

import static org.junit.jupiter.api.Assertions.assertEquals;

class DuplicateTagTest {

    private TagRepository tags;

    private JdbcClient jdbc;
    private DataSource dataSource;

    @BeforeEach
    void setUp(@TempDir Path tempDir) {
        dataSource = new DriverManagerDataSource("jdbc:sqlite:" + tempDir.resolve("t.db"));
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        jdbc = JdbcClient.create(dataSource);
        tags = new TagRepository(dataSource);
    }

    private void add(String... paths) {
        for (String path : paths) {
            jdbc.sql("INSERT INTO images(file_path) VALUES (?)").param(path).update();
        }
    }

    @Test
    @DisplayName("adding a tag twice stores it once")
    void storedOnce() {
        add("/lib/a.png");
        int id = jdbc.sql("SELECT id FROM images").query(Integer.class).single();

        tags.addTag(id, "cat");
        tags.addTag(id, "cat");

        assertEquals(1L, jdbc.sql("SELECT COUNT(*) FROM image_tags").query(Long.class).single());
    }
}
