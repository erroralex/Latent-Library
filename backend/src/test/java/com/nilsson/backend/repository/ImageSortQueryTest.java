package com.nilsson.backend.repository;

import com.nilsson.backend.model.ImageSort;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Sort orders of the folder and search queries, run against the real migrations.
 */
class ImageSortQueryTest {

    private JdbcClient jdbc;
    private ImageRepository images;
    private SearchRepository search;

    @BeforeEach
    void setUp(@TempDir Path tempDir) {
        DataSource dataSource = new DriverManagerDataSource("jdbc:sqlite:" + tempDir.resolve("sort.db"));
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        jdbc = JdbcClient.create(dataSource);
        images = new ImageRepository(dataSource);
        search = new SearchRepository(dataSource);
    }

    private void add(String path, Integer modified, int lastScanned) {
        jdbc.sql("INSERT INTO images(file_path, file_modified, last_scanned) VALUES (?, ?, ?)")
                .params(java.util.Arrays.asList(path, modified, lastScanned))
                .update();
        jdbc.sql("INSERT INTO metadata_fts(image_id, global_text) SELECT id, 'cat' FROM images WHERE file_path = ?")
                .param(path)
                .update();
    }

    @Test
    @DisplayName("largest and smallest, with an unknown size counted as smallest")
    void sizeOrders() {
        add("/lib/a.png", 1, 1);
        add("/lib/b.png", 2, 2);
        add("/lib/c.png", 3, 3); // size not known yet
        jdbc.sql("UPDATE images SET file_size = 10 WHERE file_path = '/lib/a.png'").update();
        jdbc.sql("UPDATE images SET file_size = 2000 WHERE file_path = '/lib/b.png'").update();

        assertOrder(ImageSort.LARGEST, "/lib/b.png", "/lib/a.png", "/lib/c.png");
        assertOrder(ImageSort.SMALLEST, "/lib/c.png", "/lib/a.png", "/lib/b.png");
    }

    @Test
    @DisplayName("listing info carries the modified time, falling back to last_scanned")
    void listingInfoCarriesModifiedTime() {
        add("/lib/dated.png", 300, 1);
        add("/lib/undated.png", null, 200);

        var info = images.getBulkImageInfo(List.of("/lib/dated.png", "/lib/undated.png"));

        assertEquals(300L, info.get("/lib/dated.png").modified());
        assertEquals(200L, info.get("/lib/undated.png").modified());
    }

    private void assertOrder(ImageSort sort, String... expected) {
        List<String> paths = List.of(expected);
        assertEquals(paths, images.findPathsByFolder("/lib", true, PageRequest.of(0, 10), sort).getContent());
        assertEquals(paths, search.findPaths(null, null, null, sort, 0, 10));
        assertEquals(paths, search.findPaths("cat", null, null, sort, 0, 10));
    }

    @Test
    @DisplayName("date and name orders, with mixed-case names and the last_scanned fallback")
    void orders() {
        add("/lib/z/apple.png", 300, 1);
        add("/lib/a/Banana.png", 100, 900);
        add("/lib/m/cherry.png", null, 200); // no modified time yet: falls back to last_scanned

        assertOrder(ImageSort.NEWEST, "/lib/z/apple.png", "/lib/m/cherry.png", "/lib/a/Banana.png");
        assertOrder(ImageSort.OLDEST, "/lib/a/Banana.png", "/lib/m/cherry.png", "/lib/z/apple.png");
        assertOrder(ImageSort.NAME_ASC, "/lib/z/apple.png", "/lib/a/Banana.png", "/lib/m/cherry.png");
        assertOrder(ImageSort.NAME_DESC, "/lib/m/cherry.png", "/lib/a/Banana.png", "/lib/z/apple.png");
    }

    @Test
    @DisplayName("paging through tied dates and names yields no duplicates or gaps")
    void pagingThroughTies() {
        for (int i = 0; i < 25; i++) {
            add("/lib/d%02d/same.png".formatted(i), 500, 1);
        }

        for (ImageSort sort : ImageSort.values()) {
            List<String> folder = new ArrayList<>();
            List<String> found = new ArrayList<>();
            for (int page = 0; page < 4; page++) {
                folder.addAll(images.findPathsByFolder("/lib", true, PageRequest.of(page, 7), sort).getContent());
                found.addAll(search.findPaths("cat", null, null, sort, page * 7, 7));
            }
            assertEquals(25, folder.stream().distinct().count(), sort.name());
            assertEquals(folder, found, sort.name());
            assertEquals(25, folder.size(), sort.name());
        }
    }
}
