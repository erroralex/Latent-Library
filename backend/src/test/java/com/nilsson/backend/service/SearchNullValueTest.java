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

class SearchNullValueTest {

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

    @Test
    @DisplayName("a metadata key without a value adds nothing to the search text")
    void nullValuesAreSkipped() {
        add("/lib/a.png");
        int id = images.getIdByPath("/lib/a.png");
        for (String key : List.of("Prompt", "Model", "Loras")) {
            jdbc.sql("INSERT INTO image_metadata(image_id, key, value) VALUES (?, ?, NULL)").params(id, key).update();
        }
        metadata.getMetadata(id);

        fts.updateFtsIndex(id);

        assertEquals("", jdbc.sql("SELECT global_text FROM metadata_fts").query(String.class).single());
    }
}
