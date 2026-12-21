package com.nilsson.backend.strategy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * Metadata comes from image files, so a long malformed value must not make the parsers' regular
 * expressions backtrack quadratically. The other tests pin what they matched before that fix.
 */
class RegexBacktrackingTest {

    private static final Duration LIMIT = Duration.ofSeconds(5);

    private final CommonStrategy common = new CommonStrategy();
    private final ComfyUIStrategy comfy = new ComfyUIStrategy();

    @Test
    void longParameterTextWithoutSeparatorsParsesQuickly() {
        String text = "a".repeat(300_000);

        assertTimeoutPreemptively(LIMIT, () -> common.parse(text));
    }

    @Test
    void manyUnclosedLoraTagsInAComfyPromptParseQuickly() {
        String prompt = "<lora:a".repeat(40_000);

        assertTimeoutPreemptively(LIMIT, () -> comfyLoras(prompt));
    }

    @Test
    void parametersAfterJunkAreStillRead() {
        Map<String, String> results = common.parse(
                "x\nSteps: 20, junk, :, a:, Sampler: Euler, Size:512x768, Model: a:b, Seed:   7");

        assertEquals("20", results.get("Steps"));
        assertEquals("Euler", results.get("Sampler"));
        assertEquals("512", results.get("Width"));
        assertEquals("768", results.get("Height"));
        assertEquals("a:b", results.get("Model"));
        assertEquals("7", results.get("Seed"));
    }

    @Test
    void comfyLoraTagsKeepNameAndStrength() {
        assertEquals(comfyLoras("<lora:one:0.5> <lora:two> <lora:three:0.7:0.9>"),
                comfyLoras("<lora:one:0.5>, text <lora:two>, <lora:three:0.7:0.9> <lora:unclosed"));
    }

    private String comfyLoras(String prompt) {
        ObjectMapper mapper = new ObjectMapper();
        JsonNode root = mapper.valueToTree(Map.of("nodes", List.of(Map.of(
                "id", 6, "type", "CLIPTextEncode", "widgets_values", List.of(prompt), "mode", 0))));
        Map<String, String> results = new HashMap<>();
        comfy.extract("nodes", root.get("nodes"), root, results);
        return results.get("Loras");
    }
}
