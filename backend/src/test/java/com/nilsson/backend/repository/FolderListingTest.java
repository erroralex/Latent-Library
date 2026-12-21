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

class FolderListingTest {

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
    @DisplayName("brackets, stars and question marks in a folder name are literal")
    void globCharactersAreLiteral() {
        add("/lib/art [old]/1.png", "/lib/art o/2.png", "/lib/art [old]/sub/3.png", "/lib/a?/4.png", "/lib/ab/5.png");

        assertEquals(List.of("/lib/art [old]/1.png"), list("/lib/art [old]", false));
        assertEquals(List.of("/lib/a?/4.png"), list("/lib/a?", false));
    }

    @Test
    @DisplayName("a drive root lists only the files directly on the drive")
    void driveRoot() {
        add("C:/1.png", "C:/sub/2.png", "D:/3.png");

        assertEquals(List.of("C:/1.png"), list("C:/", false));
    }

    @Test
    @DisplayName("names outside the basic plane do not shift the subfolder check")
    void astralCharacters() {
        add("/lib/\uD83C\uDFA8/1.png", "/lib/\uD83C\uDFA8/s/2.png");

        assertEquals(List.of("/lib/\uD83C\uDFA8/1.png"), list("/lib/\uD83C\uDFA8", false));
    }
}
