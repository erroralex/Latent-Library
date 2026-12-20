package com.nilsson.backend.service;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

/**
 * Auto-resolve decides which files are trashed, so each strategy is checked against the
 * real migrations.
 */
class DuplicateAutoResolveTest {

    private final UserDataManager userDataManager = mock(UserDataManager.class);
    private JdbcClient jdbc;
    private DuplicateService service;
    private Path dir;

    @BeforeEach
    void setUp(@TempDir Path tempDir) {
        dir = tempDir;
        DataSource dataSource = new DriverManagerDataSource("jdbc:sqlite:" + tempDir.resolve("dup.db"));
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        jdbc = JdbcClient.create(dataSource);
        service = new DuplicateService(dataSource, new PathService(), userDataManager, mock(DHashService.class), 2);
    }

    /** Where a test name such as "/a.png" lives: auto-resolve only weighs files that exist. */
    private String path(String name) {
        return dir.resolve(name.substring(1)).toString().replace('\\', '/');
    }

    private void add(String name, String hash, long scanned, long bytes, String resolution, String sizeText) {
        String path = path(name);
        assertDoesNotThrow(() -> Files.createFile(Path.of(path)));
        jdbc.sql("INSERT INTO images(file_path, file_hash, last_scanned, file_size) VALUES (?, ?, ?, ?)")
                .params(path, hash, scanned, bytes)
                .update();
        metadata(path, "Resolution", resolution);
        metadata(path, "FileSize", sizeText);
    }

    private void metadata(String path, String key, String value) {
        jdbc.sql("INSERT INTO image_metadata(image_id, key, value) SELECT id, ?, ? FROM images WHERE file_path = ?")
                .params(key, value, path)
                .update();
    }

    @SuppressWarnings("unchecked")
    private List<String> trashed() {
        ArgumentCaptor<List<String>> captor = ArgumentCaptor.forClass(List.class);
        verify(userDataManager, atLeastOnce()).batchDeleteFiles(captor.capture());
        return captor.getAllValues().stream().flatMap(List::stream).sorted().collect(Collectors.toList());
    }

    @ParameterizedTest(name = "{0} keeps {1}")
    @CsvSource({
            "LATEST_SCANNED, /new.png",
            "OLDEST_SCANNED, /old.png",
            "BEST_RESOLUTION, /sharp.png",
            "LARGEST_FILESIZE, /big.png",
    })
    void eachStrategyKeepsOneAndTrashesTheRest(String strategy, String survivor) {
        add("/old.png", "h", 1_000_000_000_000L, 10, "10x10", "10 B");
        add("/new.png", "h", 4_000_000_000_000L, 20, "20x20", "20 B");
        add("/sharp.png", "h", 2_000_000_000_000L, 30, "99x99", "30 B");
        add("/big.png", "h", 3_000_000_000_000L, 40, "30x30", "40 B");
        add("/unique.png", "other", 5_000_000_000_000L, 999, "999x999", "999 B");

        service.autoResolveDuplicates(strategy);

        List<String> expected = new java.util.ArrayList<>(List.of("/big.png", "/new.png", "/old.png", "/sharp.png"));
        expected.remove(survivor);
        assertEquals(expected.stream().map(this::path).toList(), trashed());
    }

    @Test
    @DisplayName("LARGEST_FILESIZE is not misled by a comma decimal in the size text")
    void largestFileSizeIgnoresLocaleFormattedText() {
        add("/small.png", "h", 2_000_000_000_000L, 900 * 1024, "10x10", "900 KB");
        add("/large.png", "h", 1_000_000_000_000L, 1_572_864, "10x10", "1,5 MB");

        service.autoResolveDuplicates("LARGEST_FILESIZE");

        assertEquals(List.of(path("/small.png")), trashed());
    }

    @ParameterizedTest(name = "{0} keeps the first path of a tie")
    @CsvSource({"LATEST_SCANNED", "OLDEST_SCANNED", "BEST_RESOLUTION", "LARGEST_FILESIZE"})
    void tiesKeepTheFirstPath(String strategy) {
        add("/b.png", "h", 1_000_000_000_000L, 10, "10x10", "10 B");
        add("/a.png", "h", 1_000_000_000_000L, 10, "10x10", "10 B");

        service.autoResolveDuplicates(strategy);

        assertEquals(List.of(path("/b.png")), trashed());
    }
}
