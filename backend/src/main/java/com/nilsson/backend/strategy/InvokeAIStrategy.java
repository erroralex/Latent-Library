package com.nilsson.backend.strategy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nilsson.backend.exception.ApplicationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Metadata extraction strategy for InvokeAI-generated images.
 * <p>
 * This strategy parses the structured JSON metadata block used by InvokeAI. It maps
 * InvokeAI-specific keys (e.g., "model_name", "positive_prompt", "cfg_scale") to the
 * application's standard metadata schema, ensuring consistency in the UI and search index.
 * <p>
 * Key functionalities:
 * - JSON Schema Mapping: Translates InvokeAI's internal property names to standard fields.
 * - Model Resolution: Extracts model names from multiple potential keys (name, weights, variant).
 * - Prompt Extraction: Identifies both positive and negative prompts from the JSON structure.
 * - Parameter Normalization: Captures CFG scale and sampler/scheduler information.
 */
@Service
public class InvokeAIStrategy implements MetadataStrategy {

    private static final Logger log = LoggerFactory.getLogger(InvokeAIStrategy.class);
    private static final ObjectMapper mapper = new ObjectMapper();
    private static final String KEY_MODEL = "Model";

    @Override
    public Map<String, String> parse(String text) {
        if (text == null || text.isBlank()) {
            return new HashMap<>();
        }

        Map<String, String> results = new HashMap<>();
        try {
            JsonNode root = mapper.readTree(text);
            Iterator<Map.Entry<String, JsonNode>> fields = root.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                extract(field.getKey(), field.getValue(), root, results);
            }
        } catch (Exception e) {
            log.error("Failed to parse InvokeAI metadata block", e);
            throw new ApplicationException("System failed to parse InvokeAI generation parameters from JSON block.", e);
        }
        return results;
    }

    @Override
    public void extract(String key, JsonNode value, JsonNode parentNode, Map<String, String> results) {
        try {
            if (!value.isTextual() && !value.isNumber()) return;
            String text = value.asText();

            switch (key) {
                case "model_name", "model_weights" -> results.put(KEY_MODEL, text);
                case "positive_prompt" -> results.put("Prompt", text);
                case "prompt" -> results.putIfAbsent("Prompt", text);
                case "negative_prompt" -> results.put("Negative", text);
                case "cfg_scale", "cfg_rescale_multiplier" -> results.put("CFG", text);
                case "sampler_name", "scheduler" -> results.putIfAbsent("Sampler", text);
                case "variant" -> results.putIfAbsent(KEY_MODEL, text);
                default -> {
                    // Other InvokeAI properties are not shown.
                }
            }
        } catch (Exception e) {
            log.error("Error during InvokeAI JSON extraction for key: {}", key, e);
        }
    }
}