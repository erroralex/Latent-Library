package com.nilsson.backend.service;

import com.nilsson.backend.repository.ImageMetadataRepository;
import com.nilsson.backend.repository.ImageRepository;
import com.nilsson.backend.repository.TagRepository;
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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SearchRowTest {

    private ImageMetadataRepository metadata;
    private ImageRepository images;
    private FtsService fts;

    private JdbcClient jdbc;
    private DataSource dataSource;

    @BeforeEach
    void setUp(@TempDir Path tempDir) {
        dataSource = new DriverManagerDataSource("jdbc:sqlite:" + tempDir.resolve("t.db"));
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        jdbc = JdbcClient.create(dataSource);
        metadata = new ImageMetadataRepository(dataSource);
        images = new ImageRepository(dataSource);
        fts = new FtsService(dataSource, metadata, new TagRepository(dataSource));
    }

    private void add(String... paths) {
        for (String path : paths) {
            jdbc.sql("INSERT INTO images(file_path) VALUES (?)").param(path).update();
        }
    }

    private long rows() {
        return jdbc.sql("SELECT COUNT(*) FROM metadata_fts").query(Long.class).single();
    }

    @Test
    @DisplayName("indexing an image again replaces its search row")
    void oneRowPerImage() {
        add("/lib/a.png", "/lib/b.png");
        int id = images.getIdByPath("/lib/b.png");

        fts.updateFtsIndex(id);
        fts.updateFtsIndex(id);

        assertEquals(1, rows());
    }

    @Test
    @DisplayName("deleting images deletes their search rows")
    void deletedWithTheImage() {
        add("/lib/a.png", "/lib/b.png", "/lib/c.png", "/lib/kept.png");
        for (String path : List.of("/lib/a.png", "/lib/b.png", "/lib/c.png", "/lib/kept.png")) {
            fts.updateFtsIndex(images.getIdByPath(path));
        }

        images.deleteByPath("/lib/a.png");
        images.deleteByPaths(List.of("/lib/b.png", "/lib/c.png"));

        assertEquals(1, rows());
    }
}
