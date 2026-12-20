package com.nilsson.backend.service;

import com.nilsson.backend.model.ImageSort;
import com.nilsson.backend.repository.ImageMetadataRepository;
import com.nilsson.backend.repository.ImageRepository;
import com.nilsson.backend.repository.SearchRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Files that are gone are hidden, never forgotten. Checked against the real migrations. */
class MissingFilesTest {

    @TempDir
    Path dir;

    private JdbcClient jdbc;
    private ImageRepository images;
    private SearchRepository search;
    private ImageMetadataRepository metadata;
    private DuplicateService duplicates;
    private IndexingService indexing;
    private final UserDataManager dataManager = mock(UserDataManager.class);
    private final MetadataService metaService = mock(MetadataService.class);

    @BeforeEach
    void setUp() {
        DataSource dataSource = new DriverManagerDataSource("jdbc:sqlite:" + dir.resolve("t.db"));
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        jdbc = JdbcClient.create(dataSource);
        images = new ImageRepository(dataSource);
        search = new SearchRepository(dataSource);
        metadata = new ImageMetadataRepository(dataSource);
        PathService paths = new PathService();
        duplicates = new DuplicateService(dataSource, paths, dataManager, mock(DHashService.class), 2);
        indexing = new IndexingService(images, metaService, dataManager, paths, mock(ThumbnailService.class),
                mock(DHashService.class), mock(IndexingStatusTracker.class), 500, 5000);
    }

    private String path(String name) {
        return new PathService().getNormalizedAbsolutePath(dir.resolve(name).toFile());
    }

    private File file(String name) throws IOException {
        Path file = dir.resolve(name);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, name).toFile();
    }

    private String row(String name) {
        String path = path(name);
        jdbc.sql("INSERT INTO images(file_path, file_hash, dhash, rating) VALUES (?, 'h', 7, 4)").param(path).update();
        return path;
    }

    private List<String> listed() {
        return images.findPathsByFolder(path("lib"), true, PageRequest.of(0, 10), ImageSort.NAME_ASC).getContent();
    }

    @Test
    @DisplayName("a missing folder hides everything in it and keeps the rows")
    void missingFolder() {
        row("lib/gone/a.png");
        row("lib/gone/b.png");
        row("lib/gone/c.png");

        indexing.reconcileLibrary();

        assertEquals(List.of(), listed());
        assertEquals(3, jdbc.sql("SELECT COUNT(*) FROM images WHERE rating = 4").query(Integer.class).single());
    }

    @Test
    @DisplayName("a file that returns is shown and read again, with its rating")
    void returningFile() throws IOException {
        String path = row("lib/sub/a.png");
        indexing.reconcileLibrary();
        File returned = file("lib/sub/a.png");

        indexing.reconcileLibrary();

        assertEquals(List.of(path), listed());
        assertEquals(4, images.getRating(path));
        verify(dataManager).refreshHash(returned);
        verify(metaService, timeout(5000)).getExtractedData(returned);
        verify(dataManager, timeout(5000)).cacheMetadata(eq(returned), any(), anyLong());
    }

    @Test
    @DisplayName("listing, counts, search, filter values and duplicates leave missing files out")
    void missingFilesAreLeftOut() throws IOException {
        file("lib/here.png");
        String here = row("lib/here.png");
        String gone = row("lib/gone.png");
        metadata.saveMetadata(images.getIdByPath(here), Map.of("Model", "kept"));
        metadata.saveMetadata(images.getIdByPath(gone), Map.of("Model", "lost"));
        images.setMissing(gone, true);

        var page = images.findPathsByFolder(path("lib"), false, PageRequest.of(0, 1), ImageSort.NAME_ASC);

        assertEquals(List.of(here), page.getContent());
        assertEquals(1, page.getTotalElements());
        assertEquals(1, search.countPaths(null, Map.of(), null));
        assertEquals(List.of("kept"), metadata.getDistinctValues("Model"));
        assertEquals(1, duplicates.getStatus().get("totalImages"));
        assertEquals(List.of(), duplicates.findDuplicatePairs());
    }

    @Test
    @DisplayName("auto-resolve never keeps a file that is gone over one that is there")
    void autoResolveKeepsAnExistingFile() throws IOException {
        file("lib/b.png");
        row("lib/a.png"); // gone, not yet marked, and first of the tie
        row("lib/b.png");

        duplicates.autoResolveDuplicates("LATEST_SCANNED");

        verify(dataManager, atLeastOnce()).batchDeleteFiles(List.of());
        verify(dataManager, never()).batchDeleteFiles(argThat(list -> !list.isEmpty()));
    }
}
