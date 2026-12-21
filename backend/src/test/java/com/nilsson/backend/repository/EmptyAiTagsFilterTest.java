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
import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EmptyAiTagsFilterTest {

    private SearchRepository search;

    private JdbcClient jdbc;
    private DataSource dataSource;

    @BeforeEach
    void setUp(@TempDir Path tempDir) {
        dataSource = new DriverManagerDataSource("jdbc:sqlite:" + tempDir.resolve("t.db"));
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        jdbc = JdbcClient.create(dataSource);
        search = new SearchRepository(dataSource);
    }

    private void add(String... paths) {
        for (String path : paths) {
            jdbc.sql("INSERT INTO images(file_path) VALUES (?)").param(path).update();
        }
    }

    @Test
    @DisplayName("includeAiTags without a value is ignored")
    void ignored() {
        add("/lib/a.png");
        jdbc.sql("INSERT INTO metadata_fts(rowid, image_id, global_text) SELECT id, id, 'cat' FROM images").update();

        for (List<String> values : Arrays.asList(List.<String>of(), Arrays.asList((String) null), null)) {
            Map<String, List<String>> filters = new java.util.HashMap<>();
            filters.put("includeAiTags", values);

            assertEquals(List.of("/lib/a.png"), search.findIds("cat", filters).stream().map(id -> "/lib/a.png").toList());
        }
    }
}
