package com.nilsson.backend.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.nilsson.backend.strategy.ComfyUIStrategy;
import com.nilsson.backend.strategy.CommonStrategy;
import com.nilsson.backend.strategy.InvokeAIStrategy;
import com.nilsson.backend.strategy.NovelAIStrategy;
import com.nilsson.backend.strategy.SwarmUIStrategy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;

/**
 * Reads real images from {@code test-images/} at the repository root: each must decode, and show
 * the metadata recorded in {@code test-images/recorded.json}. The folder is gitignored, because
 * the images are not ours to publish, so this is skipped where it is absent (as in CI).
 * <p>
 * After adding images, or an intended change in parser output, record again with
 * {@code ./mvnw test -Dtest=LocalImagesTest -Dimages.record=true}.
 */
class LocalImagesTest {

    private static final File FOLDER = new File("../test-images");
    private static final File RECORDED = new File(FOLDER, "recorded.json");

    private final ObjectMapper mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    @Test
    @DisplayName("Local images decode and keep their recorded metadata")
    void localImagesMatchRecordings() throws IOException {
        File[] images = FOLDER.listFiles((dir, name) -> name.toLowerCase().matches(".*\\.(png|jpe?g|webp)"));
        assumeTrue(images != null && images.length > 0, "No images in " + FOLDER);

        MetadataService service = new MetadataService(
                List.of(new ComfyUIStrategy(), new CommonStrategy(), new InvokeAIStrategy(),
                        new NovelAIStrategy(), new SwarmUIStrategy()),
                new TextParamsParser(mock(UserDataManager.class)));

        Map<String, Map<String, String>> actual = new TreeMap<>();
        List<String> differences = new ArrayList<>();
        for (File image : images) {
            Map<String, String> metadata = new TreeMap<>(service.getExtractedData(image));
            metadata.remove("FileSize"); // formatted in the machine's locale
            actual.put(image.getName(), metadata);
            try {
                ImageDecoder.decode(image, decoded -> null);
            } catch (IOException e) {
                differences.add(image.getName() + " does not decode: " + e.getMessage());
            }
        }

        if (Boolean.getBoolean("images.record")) {
            mapper.writeValue(RECORDED, actual);
        } else {
            compare(actual, differences);
        }
        assertEquals("", String.join("\n", differences));
    }

    private void compare(Map<String, Map<String, String>> actual, List<String> differences) throws IOException {
        assertTrue(RECORDED.isFile(), "Nothing recorded yet, run with -Dimages.record=true");
        Map<String, Map<String, String>> expected = mapper.readValue(RECORDED, new TypeReference<>() {
        });
        TreeSet<String> files = new TreeSet<>(expected.keySet());
        files.addAll(actual.keySet());
        for (String file : files) {
            Map<String, String> before = expected.getOrDefault(file, Map.of());
            Map<String, String> after = actual.getOrDefault(file, Map.of());
            TreeSet<String> names = new TreeSet<>(before.keySet());
            names.addAll(after.keySet());
            for (String name : names) {
                if (!Objects.equals(before.get(name), after.get(name))) {
                    differences.add(file + " " + name + ": recorded " + before.get(name) + ", now " + after.get(name));
                }
            }
        }
    }
}
