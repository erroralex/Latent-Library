package com.nilsson.backend.service;

import com.nilsson.backend.model.CreateCollectionRequest;
import com.nilsson.backend.repository.CollectionRepository;
import com.nilsson.backend.repository.ImageRepository;
import com.nilsson.backend.repository.SearchRepository;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit test suite for the {@link CollectionService}, validating the business logic for
 * manual and smart image collections.
 * <p>
 * This class ensures the integrity of the collection management system by verifying:
 * <ul>
 *   <li><b>Lifecycle Management:</b> Confirms that collections can be created, updated,
 *   and deleted with proper repository delegation.</li>
 *   <li><b>Image Association:</b> Validates the logic for adding images to collections,
 *   including the automatic removal of blacklisted exclusions.</li>
 *   <li><b>Data Consistency:</b> Ensures that existence checks are performed before
 *   destructive operations like deletion.</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class CollectionServiceTest {

    @Mock
    private CollectionRepository collectionRepository;

    @Mock
    private ImageRepository imageRepository;

    @Mock
    private SearchRepository searchRepository;

    @InjectMocks
    private CollectionService collectionService;

    @Test
    @DisplayName("createCollection should delegate to repository")
    void createCollection_ShouldCallRepository() {
        CreateCollectionRequest req = new CreateCollectionRequest("My Best AI Art", false, null);

        collectionService.createCollection(req);

        verify(collectionRepository).create("My Best AI Art", false, null);
    }

    @Test
    @DisplayName("addImageToCollection should update repository and clear exclusions")
    void addImageToCollection_ShouldVerifyUniqueness() {
        collectionService.addImageToCollection("Favorites", 100);

        verify(collectionRepository).addImage("Favorites", 100);
        verify(collectionRepository).removeExclusion("Favorites", 100);
    }

    @Test
    @DisplayName("deleteCollection should verify existence before removal")
    void deleteCollection_ShouldCheckExistence() {
        when(collectionRepository.get("OldStuff")).thenReturn(Optional.of(new CreateCollectionRequest("OldStuff", false, null)));

        collectionService.deleteCollection("OldStuff");

        verify(collectionRepository).delete("OldStuff");
    }

    @Test
    @DisplayName("Smart collection previews should apply the collection's exclusions")
    void getPreviewPaths_SmartCollection_ShouldApplyExclusions() {
        when(collectionRepository.get("Smart"))
                .thenReturn(Optional.of(new CreateCollectionRequest("Smart", true, null)));
        when(searchRepository.findPreviewPaths(isNull(), anyMap(), eq("Smart"), eq(4)))
                .thenReturn(List.of("/kept.png"));

        assertEquals(List.of("/kept.png"), collectionService.getPreviewPaths("Smart"));
    }

    private static CreateCollectionRequest smart(CreateCollectionRequest.CollectionFilters filters) {
        return new CreateCollectionRequest("Smart", true, filters);
    }

    private static final CreateCollectionRequest.CollectionFilters ALL_FILTERS =
            new CreateCollectionRequest.CollectionFilters(
                    List.of("sdxl"), List.of("detail"), List.of("euler"), "5", List.of("red", "fox"));
    private static final CreateCollectionRequest.CollectionFilters BLANK_FILTERS =
            new CreateCollectionRequest.CollectionFilters(List.of(), null, List.of(), " ", List.of());
    private static final Map<String, List<String>> ALL_SEARCH_FILTERS = Map.of(
            "Model", List.of("sdxl"), "Loras", List.of("detail"),
            "Sampler", List.of("euler"), "Rating", List.of("5"));

    @Test
    @DisplayName("A new smart collection is filled by every filter and the joined prompt words")
    void createSmartCollection_searchesByAllFilters() {
        when(searchRepository.findIds("red fox", ALL_SEARCH_FILTERS)).thenReturn(List.of(1, 2));

        collectionService.createCollection(smart(ALL_FILTERS));

        verify(collectionRepository).addSmartImages("Smart", List.of(1, 2));
    }

    @Test
    @DisplayName("Empty and blank filters are left out of the search")
    void createSmartCollection_skipsBlankFilters() {
        when(searchRepository.findIds(null, Map.of())).thenReturn(List.of(3));

        collectionService.createCollection(smart(BLANK_FILTERS));

        verify(collectionRepository).addSmartImages("Smart", List.of(3));
    }

    @Test
    @DisplayName("A smart collection preview searches by the same filters")
    void getPreviewPaths_searchesByAllFilters() {
        when(collectionRepository.get("Smart")).thenReturn(Optional.of(smart(ALL_FILTERS)));
        when(searchRepository.findPreviewPaths("red fox", ALL_SEARCH_FILTERS, "Smart", 4))
                .thenReturn(List.of("/a.png"));

        assertEquals(List.of("/a.png"), collectionService.getPreviewPaths("Smart"));
    }

    @Test
    @DisplayName("Previews of manual and unnamed collections do not search")
    void getPreviewPaths_manualOrUnnamed() {
        when(collectionRepository.get("Manual"))
                .thenReturn(Optional.of(new CreateCollectionRequest("Manual", false, null)));
        when(collectionRepository.getFilePaths("Manual")).thenReturn(List.of("/m.png"));

        assertEquals(List.of("/m.png"), collectionService.getPreviewPaths("Manual"));
        assertEquals(List.of(), collectionService.getPreviewPaths(" "));
        assertEquals(List.of(), collectionService.getPreviewPaths(null));
    }
}
