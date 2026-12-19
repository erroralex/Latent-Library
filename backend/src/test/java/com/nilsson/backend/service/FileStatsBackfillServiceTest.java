package com.nilsson.backend.service;

import com.nilsson.backend.repository.ImageRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class FileStatsBackfillServiceTest {

    @TempDir
    Path tempDir;

    private ImageRepository repository;
    private JdbcClient jdbc;
    private FileStatsBackfillService service;

    @BeforeEach
    void setUp() {
        DataSource dataSource = new DriverManagerDataSource("jdbc:sqlite:" + tempDir.resolve("library.db"));
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        repository = new ImageRepository(dataSource);
        jdbc = JdbcClient.create(dataSource);
        // Batch size 2, so the rows below span several batches.
        service = new FileStatsBackfillService(repository, new PathService(), 2);
    }

    @Test
    @Timeout(30)
    @DisplayName("backfill fills missing dates and sizes, gets past unreadable files and keeps every row")
    void backfill() throws IOException {
        String gone1 = register("gone1.png");
        String gone2 = register("gone2.png");
        String gone3 = register("gone3.png");
        String first = register(createFile("first.png", 1_000_000L));
        String second = register(createFile("second.png", 2_000_000L));
        String known = register(createFile("known.png", 3_000_000L));
        repository.updateFileStats(known, 42L, 7L);
        // A row from before sizes were stored: it has a date but no size.
        String dated = register(createFile("dated.png", 4_000_000L));
        jdbc.sql("UPDATE images SET file_modified = 1 WHERE file_path = ?").param(dated).update();

        service.backfill();

        assertEquals(new ImageRepository.FileStats(1_000_000L, 3L), repository.getFileStats(first));
        assertEquals(new ImageRepository.FileStats(2_000_000L, 3L), repository.getFileStats(second));
        assertEquals(new ImageRepository.FileStats(42L, 7L), repository.getFileStats(known));
        assertEquals(new ImageRepository.FileStats(4_000_000L, 3L), repository.getFileStats(dated));
        for (String path : new String[]{gone1, gone2, gone3}) {
            assertNull(repository.getFileStats(path).size());
            assertEquals(true, repository.getIdByPath(path) > 0);
        }
    }

    private File createFile(String name, long modified) throws IOException {
        File file = Files.writeString(tempDir.resolve(name), "abc").toFile();
        assertEquals(true, file.setLastModified(modified));
        return file;
    }

    private String register(File file) {
        return register(file.getName());
    }

    private String register(String name) {
        String path = tempDir.resolve(name).toString().replace("\\", "/");
        repository.getOrCreateId(path, "hash-" + name);
        return path;
    }
}
