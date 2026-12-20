package com.nilsson.backend.service;

import com.nilsson.backend.repository.ImageMetadataRepository;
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

import static org.junit.jupiter.api.Assertions.assertEquals;

class DataRepairServiceTest {

    private JdbcClient jdbc;
    private DataRepairService repair;

    @BeforeEach
    void setUp(@TempDir Path tempDir) {
        DataSource dataSource = new DriverManagerDataSource("jdbc:sqlite:" + tempDir.resolve("repair.db"));
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        jdbc = JdbcClient.create(dataSource);
        repair = new DataRepairService(dataSource, new FtsService(dataSource,
                new ImageMetadataRepository(dataSource), new TagRepository(dataSource)));
        jdbc.sql("INSERT INTO images(id, file_path) VALUES (7, '/lib/a.png')").update();
        jdbc.sql("INSERT INTO image_metadata(image_id, key, value) VALUES (7, 'Prompt', 'cat')").update();
    }

    private List<String> searchRows() {
        return jdbc.sql("SELECT rowid || ':' || global_text FROM metadata_fts ORDER BY rowid")
                .query(String.class).list();
    }

    private void addSearchRow(int rowid, String text) {
        jdbc.sql("INSERT INTO metadata_fts(rowid, image_id, global_text) VALUES (?, 7, ?)")
                .params(rowid, text).update();
    }

    @Test
    @DisplayName("search rows keyed by another rowid are cleared and rebuilt")
    void rebuildsMisKeyedRows() {
        addSearchRow(1, "stale");
        addSearchRow(2, "stale");

        repair.repair();

        assertEquals(List.of("7:cat"), searchRows());
    }

    @Test
    @DisplayName("an empty search table is rebuilt when images exist")
    void rebuildsEmptiedTable() {
        repair.repair();

        assertEquals(List.of("7:cat"), searchRows());
    }

    @Test
    @DisplayName("duplicate tags are reduced to one")
    void removesDuplicateTags() {
        jdbc.sql("INSERT INTO image_tags(image_id, tag) VALUES (7, 'a'), (7, 'a'), (7, 'b')").update();

        repair.repair();

        assertEquals(List.of("a", "b"),
                jdbc.sql("SELECT tag FROM image_tags ORDER BY tag").query(String.class).list());
    }

    @Test
    @DisplayName("a sound search table is left alone")
    void leavesSoundRows() {
        addSearchRow(7, "untouched");

        repair.repair();

        assertEquals(List.of("7:untouched"), searchRows());
    }
}
