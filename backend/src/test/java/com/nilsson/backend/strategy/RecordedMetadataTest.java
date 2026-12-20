package com.nilsson.backend.strategy;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nilsson.backend.service.MetadataService;
import com.nilsson.backend.service.TextParamsParser;
import com.nilsson.backend.service.UserDataManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Holds the parsers to their recorded output, so a change to them cannot silently alter what
 * existing images show. The samples are synthetic and shared with the Rust edition.
 * <p>
 * If a change in output is intended, update the affected lines of {@code golden/metadata.jsonl}.
 */
class RecordedMetadataTest {

    /** The text after this prefix comes from the JSON library and may differ between versions. */
    private static final String JSON_ERROR = "Error parsing JSON: ";

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @DisplayName("Parser output matches the recordings")
    void parsersMatchRecordedOutput() throws IOException {
        UserDataManager customNodes = mock(UserDataManager.class);
        when(customNodes.getCustomPromptNodes()).thenReturn(List.of("primitivestring", "customprompt"));
        when(customNodes.getCustomLoraNodes()).thenReturn(List.of("lorastack", "customlora"));

        MetadataService plain = service(new ComfyUIStrategy());
        MetadataService custom = service(new ComfyUIStrategy(customNodes));

        List<String> differences = new ArrayList<>();
        int records = 0;
        try (InputStream in = Objects.requireNonNull(getClass().getResourceAsStream("/golden/metadata.jsonl"));
             BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                JsonNode recording = mapper.readTree(line);
                String sample = recording.get("sample").asText();
                String raw = recording.path("raw").asText("");
                compare(sample, recording.get("parsed"), plain, raw, differences);
                compare(sample + " (custom nodes)", recording.get("parsed_custom_nodes"), custom, raw, differences);
                records++;
            }
        }

        assertTrue(records > 250, "Only " + records + " recordings");
        assertEquals("", String.join("\n", differences));
    }

    private MetadataService service(ComfyUIStrategy comfy) {
        CommonStrategy common = new CommonStrategy();
        return new MetadataService(
                List.of(comfy, common, new InvokeAIStrategy(), new NovelAIStrategy(), new SwarmUIStrategy()),
                new TextParamsParser(mock(UserDataManager.class)));
    }

    private void compare(String sample, JsonNode recorded, MetadataService service, String raw,
                         List<String> differences) {
        Map<String, String> expected = mapper.convertValue(recorded, new TypeReference<>() {
        });
        Map<String, String> actual;
        try {
            actual = service.processRawMetadata(raw);
        } catch (Exception e) {
            actual = Map.of("error", e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        TreeSet<String> names = new TreeSet<>(expected.keySet());
        names.addAll(actual.keySet());
        // Read from the file itself, not from its metadata.
        names.remove("FileSize");
        names.remove("Resolution");
        for (String name : names) {
            String before = comparable(expected.get(name));
            String after = comparable(actual.get(name));
            if (!Objects.equals(before, after)) {
                differences.add(sample + " " + name + ": recorded " + before + ", now " + after);
            }
        }
    }

    private String comparable(String value) {
        return value != null && value.startsWith(JSON_ERROR) ? JSON_ERROR : value;
    }
}
