package com.nilsson.backend.service;

import com.nilsson.backend.repository.ImageRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class FileModifiedBackfillServiceTest {

    @TempDir
    Path tempDir;

    private ImageRepository repository;
    private FileModifiedBackfillService service;

    @BeforeEach
    void setUp() {
        DataSource dataSource = new DriverManagerDataSource("jdbc:sqlite:" + tempDir.resolve("library.db"));
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        repository = new ImageRepository(dataSource);
        // Batch size 2, so the rows below span several batches.
        service = new FileModifiedBackfillService(repository, new PathService(), 2);
    }

    @Test
    @Timeout(30)
    @DisplayName("backfill fills missing dates, gets past unreadable files and keeps every row")
    void backfill() throws IOException {
        String gone1 = register("gone1.png");
        String gone2 = register("gone2.png");
        String gone3 = register("gone3.png");
        String first = register(createFile("first.png", 1_000_000L));
        String second = register(createFile("second.png", 2_000_000L));
        String known = register(createFile("known.png", 3_000_000L));
        repository.updateFileModified(known, 42L);

        service.backfill();

        assertEquals(1_000_000L, repository.getFileModified(first));
        assertEquals(2_000_000L, repository.getFileModified(second));
        assertEquals(42L, repository.getFileModified(known));
        for (String path : new String[]{gone1, gone2, gone3}) {
            assertNull(repository.getFileModified(path));
            assertEquals(true, repository.getIdByPath(path) > 0);
        }
    }

    private File createFile(String name, long modified) throws IOException {
        File file = Files.createFile(tempDir.resolve(name)).toFile();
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
