package com.nilsson.backend.repository;

import com.nilsson.backend.model.ImageSort;
import org.springframework.data.domain.PageRequest;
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

class RecursiveListingTest {

    private ImageRepository images;

    private JdbcClient jdbc;
    private DataSource dataSource;

    @BeforeEach
    void setUp(@TempDir Path tempDir) {
        dataSource = new DriverManagerDataSource("jdbc:sqlite:" + tempDir.resolve("t.db"));
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        jdbc = JdbcClient.create(dataSource);
        images = new ImageRepository(dataSource);
    }

    private void add(String... paths) {
        for (String path : paths) {
            jdbc.sql("INSERT INTO images(file_path) VALUES (?)").param(path).update();
        }
    }

    private List<String> list(String folder, boolean recursive) {
        var page = images.findPathsByFolder(folder, recursive, PageRequest.of(0, 10), ImageSort.NAME_ASC);
        assertEquals(page.getContent().size(), page.getTotalElements());
        return page.getContent();
    }

    @Test
    @DisplayName("wildcard characters in a folder name are literal")
    void wildcardsAreLiteral() {
        add("/lib/a_b/1.png", "/lib/axb/2.png", "/lib/50%/3.png", "/lib/50 off/4.png");

        assertEquals(List.of("/lib/a_b/1.png"), list("/lib/a_b", true));
        assertEquals(List.of("/lib/50%/3.png"), list("/lib/50%", true));
    }

    @Test
    @DisplayName("a sibling that shares the prefix is not listed")
    void siblingPrefix() {
        add("/lib/a/1.png", "/lib/a/sub/2.png", "/lib/ab/3.png", "/lib/a.png");

        assertEquals(List.of("/lib/a/1.png", "/lib/a/sub/2.png"), list("/lib/a", true));
    }

    @Test
    @DisplayName("a drive root, which ends in a slash, lists the drive")
    void driveRoot() {
        add("C:/1.png", "C:/sub/2.png", "D:/3.png");

        assertEquals(List.of("C:/1.png", "C:/sub/2.png"), list("C:/", true));
    }
}
