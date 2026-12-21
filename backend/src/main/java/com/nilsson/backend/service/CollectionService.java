package com.nilsson.backend.service;

import com.nilsson.backend.exception.ResourceNotFoundException;
import com.nilsson.backend.exception.ValidationException;
import com.nilsson.backend.model.CreateCollectionRequest;
import com.nilsson.backend.repository.CollectionRepository;
import com.nilsson.backend.repository.SearchRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Service responsible for managing image collections, including both static and dynamic "smart" collections.
 * <p>
 * This service provides the business logic for creating, updating, and deleting collections. It handles
 * the orchestration between the collection repository and the search repository to facilitate
 * "Smart Collections"—dynamic groupings of images based on metadata filters (e.g., specific models,
 * samplers, or ratings).
 * <p>
 * Key Responsibilities:
 * <ul>
 *   <li><b>Collection Lifecycle:</b> Manages the persistence and retrieval of collection definitions.</li>
 *   <li><b>Smart Population:</b> Executes complex search queries to automatically populate collections
 *   based on user-defined criteria.</li>
 *   <li><b>Manual Overrides:</b> Supports explicit addition, removal, and blacklisting of images
 *   within collections, allowing for fine-grained user control.</li>
 *   <li><b>Atomic Updates:</b> Ensures database consistency during collection modifications using
 *   Spring's transactional management.</li>
 * </ul>
 */
@Service
public class CollectionService {

    private final CollectionRepository collectionRepository;
    private final SearchRepository searchRepository;

    public CollectionService(CollectionRepository collectionRepository, SearchRepository searchRepository) {
        this.collectionRepository = collectionRepository;
        this.searchRepository = searchRepository;
    }

    public List<String> getCollections() {
        return collectionRepository.getAllNames();
    }

    public Optional<CreateCollectionRequest> getCollectionDetails(String name) {
        if (name == null || name.isBlank()) {
            throw new ValidationException("Collection name cannot be empty.");
        }
        return collectionRepository.get(name);
    }

    @Transactional
    public void createCollection(CreateCollectionRequest request) {
        if (request == null || request.name() == null || request.name().isBlank()) {
            throw new ValidationException("Invalid collection creation request.");
        }
        collectionRepository.create(request.name(), request.isSmart(), request.filters());
        populateSmartCollection(request);
    }

    @Transactional
    public void updateCollection(String oldName, CreateCollectionRequest request) {
        if (oldName == null || oldName.isBlank()) {
            throw new ValidationException("Original collection name is required for update.");
        }
        if (request == null || request.name() == null || request.name().isBlank()) {
            throw new ValidationException("Updated collection request is invalid.");
        }

        if (collectionRepository.get(oldName).isEmpty()) {
            throw new ResourceNotFoundException("Collection", oldName);
        }

        collectionRepository.update(oldName, request.name(), request.isSmart(), request.filters());
        if (request.isSmart()) {
            collectionRepository.removeAllImages(request.name());
            populateSmartCollection(request);
        }
    }

    private void populateSmartCollection(CreateCollectionRequest request) {
        if (request.isSmart() && request.filters() != null) {
            CreateCollectionRequest.CollectionFilters f = request.filters();
            collectionRepository.addSmartImages(request.name(),
                    searchRepository.findIds(searchQuery(f), searchFilters(f)));
        }
    }

    /** The search filters that a smart collection's definition stands for. */
    private static Map<String, List<String>> searchFilters(CreateCollectionRequest.CollectionFilters f) {
        Map<String, List<String>> filters = new HashMap<>();
        if (f == null) return filters;
        putIfAny(filters, "Model", f.models());
        putIfAny(filters, "Sampler", f.samplers());
        putIfAny(filters, "Loras", f.loras());
        if (f.rating() != null && !f.rating().isBlank()) filters.put("Rating", List.of(f.rating()));
        return filters;
    }

    private static void putIfAny(Map<String, List<String>> filters, String name, List<String> values) {
        if (values != null && !values.isEmpty()) filters.put(name, values);
    }

    private static String searchQuery(CreateCollectionRequest.CollectionFilters f) {
        return f != null && f.prompt() != null && !f.prompt().isEmpty() ? String.join(" ", f.prompt()) : null;
    }

    public void deleteCollection(String name) {
        if (name == null || name.isBlank()) {
            throw new ValidationException("Collection name is required for deletion.");
        }
        if (collectionRepository.get(name).isEmpty()) {
            throw new ResourceNotFoundException("Collection", name);
        }
        collectionRepository.delete(name);
    }

    public void addImageToCollection(String collectionName, int imageId) {
        if (collectionName == null || collectionName.isBlank()) {
            throw new ValidationException("Collection name is required.");
        }
        if (imageId <= 0) {
            throw new ValidationException("Invalid image ID.");
        }

        collectionRepository.addImage(collectionName, imageId);
        collectionRepository.removeExclusion(collectionName, imageId);
    }

    @Transactional
    public void addImagesToCollection(String collectionName, List<Integer> imageIds) {
        if (collectionName == null || collectionName.isBlank()) {
            throw new ValidationException("Collection name is required.");
        }
        if (imageIds == null || imageIds.isEmpty()) {
            return;
        }

        collectionRepository.addImages(collectionName, imageIds);
        collectionRepository.removeExclusions(collectionName, imageIds);
    }

    @Transactional
    public void removeImagesFromCollection(String collectionName, List<Integer> imageIds) {
        if (collectionName == null || collectionName.isBlank()) {
            throw new ValidationException("Collection name is required.");
        }
        if (imageIds == null || imageIds.isEmpty()) {
            return;
        }

        collectionRepository.removeImages(collectionName, imageIds);
    }

    public void blacklistImageFromCollection(String collectionName, int imageId) {
        if (collectionName == null || collectionName.isBlank()) {
            throw new ValidationException("Collection name is required.");
        }
        if (imageId <= 0) {
            throw new ValidationException("Invalid image ID.");
        }

        collectionRepository.addExclusion(collectionName, imageId);
    }

    @Transactional
    public void blacklistImagesFromCollection(String collectionName, List<Integer> imageIds) {
        if (collectionName == null || collectionName.isBlank()) {
            throw new ValidationException("Collection name is required.");
        }
        if (imageIds == null || imageIds.isEmpty()) {
            return;
        }

        collectionRepository.addExclusions(collectionName, imageIds);
    }

    public List<String> getPreviewPaths(String collectionName) {
        if (collectionName == null || collectionName.isBlank()) {
            return List.of();
        }
        Optional<CreateCollectionRequest> details = collectionRepository.get(collectionName);
        if (details.isPresent() && details.get().isSmart()) {
            CreateCollectionRequest.CollectionFilters f = details.get().filters();
            return searchRepository.findPreviewPaths(searchQuery(f), searchFilters(f), collectionName, 4);
        }
        return collectionRepository.getFilePaths(collectionName);
    }

    @Transactional
    public List<String> getFilePathsFromCollection(String collectionName) {
        rebuildIfSmart(collectionName);
        return collectionRepository.getFilePaths(collectionName);
    }

    /** Rebuilds a smart collection from its filters. Manual collections are left as they are. */
    @Transactional
    public void refreshSmartCollection(String collectionName) {
        rebuildIfSmart(collectionName);
    }

    /** Runs in the caller's transaction. */
    private void rebuildIfSmart(String collectionName) {
        if (collectionName == null || collectionName.isBlank()) {
            throw new ValidationException("Collection name is required.");
        }

        Optional<CreateCollectionRequest> details = collectionRepository.get(collectionName);
        if (details.isEmpty()) {
            throw new ResourceNotFoundException("Collection", collectionName);
        }

        if (details.get().isSmart()) {
            collectionRepository.removeAllImages(collectionName);
            populateSmartCollection(details.get());
        }
    }
}
