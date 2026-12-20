package com.nilsson.backend.service;

import com.nilsson.backend.repository.ImageRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

class ExcludedFolderTest {

    private final IndexingService service = new IndexingService(mock(ImageRepository.class),
            mock(MetadataService.class), mock(UserDataManager.class), new PathService(),
            mock(ThumbnailService.class), mock(DHashService.class), mock(IndexingStatusTracker.class),
            1, 1, 1, 1);

    @Test
    @DisplayName("excluding a folder leaves the sibling that shares its prefix")
    void excludesWholeFolderNames(@TempDir Path root) throws IOException {
        for (String name : List.of("a/1.png", "ab/2.png")) {
            Path file = root.resolve(name);
            Files.createDirectories(file.getParent());
            Files.createFile(file);
        }
        String excluded = root.resolve("a").toString();

        for (String entry : List.of(excluded, excluded + File.separator)) {
            List<String> found = service.getImagesInFolder(root.toFile(), true, List.of(entry)).stream()
                    .map(File::getName).toList();

            assertEquals(List.of("2.png"), found);
        }
    }
}
