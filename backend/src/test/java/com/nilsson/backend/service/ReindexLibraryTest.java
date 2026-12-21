package com.nilsson.backend.service;

import com.nilsson.backend.repository.ImageRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Re-indexing reads the library's files again and forgets nothing the user added. */
class ReindexLibraryTest {

    @TempDir
    Path dir;

    private JdbcClient jdbc;
    private IndexingService indexing;
    private final PathService paths = new PathService();
    private final UserDataManager dataManager = mock(UserDataManager.class);
    private final MetadataService metaService = mock(MetadataService.class);

    @BeforeEach
    void setUp() {
        DataSource dataSource = new DriverManagerDataSource("jdbc:sqlite:" + dir.resolve("t.db"));
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        jdbc = JdbcClient.create(dataSource);
        indexing = new IndexingService(new ImageRepository(dataSource), metaService, dataManager, paths,
                mock(ThumbnailService.class), mock(DHashService.class), mock(IndexingStatusTracker.class), 500, 5000);
        // Everything has been read before: re-indexing must not care.
        when(dataManager.hasCachedMetadata(any())).thenReturn(true);
    }

    private File file(String name) throws IOException {
        Path file = dir.resolve(name);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, name).toFile();
    }

    private void row(File file) {
        jdbc.sql("INSERT INTO images(file_path, file_hash, rating) VALUES (?, 'h', 4)")
                .param(paths.getNormalizedAbsolutePath(file))
                .update();
    }

    private int ratedRows() {
        return jdbc.sql("SELECT COUNT(*) FROM images WHERE rating = 4").query(Integer.class).single();
    }

    @Test
    @DisplayName("every file that is there is read again, in any folder, and rows are kept")
    void readsEveryPresentFileAgain() throws IOException {
        File first = file("one/a.png");
        File second = file("two/b.png");
        File gone = dir.resolve("three/c.png").toFile();
        row(first);
        row(second);
        row(gone);

        indexing.reindexLibrary().join();

        verify(dataManager).cacheMetadata(eq(first), any(), anyLong());
        verify(dataManager).cacheMetadata(eq(second), any(), anyLong());
        verify(metaService, never()).getExtractedData(gone);
        assertEquals(3, ratedRows());
    }

    @Test
    @DisplayName("files in excluded folders are not read")
    void leavesExcludedFoldersAlone() throws IOException {
        File hidden = file("private/a.png");
        row(hidden);
        when(dataManager.getExcludedPaths())
                .thenReturn(List.of(paths.getNormalizedAbsolutePath(hidden.getParentFile())));

        indexing.reindexLibrary().join();

        verify(metaService, never()).getExtractedData(any());
    }
}
