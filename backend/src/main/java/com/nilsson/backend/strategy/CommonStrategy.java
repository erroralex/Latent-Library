package com.nilsson.backend.strategy;

import com.fasterxml.jackson.databind.JsonNode;
import com.nilsson.backend.exception.ApplicationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Standardized parsing implementation for image generation metadata, primarily targeting the Automatic1111/Forge format.
 * <p>
 * This strategy is the most versatile, capable of processing both raw text blocks (the "Parameters" chunk)
 * and structured JSON input. It implements complex regex-based parsing to separate positive prompts,
 * negative prompts, and technical parameters (Steps, Sampler, CFG, etc.). It also includes specialized
 * logic for extracting LoRA tags and strengths directly from the prompt text.
 * <p>
 * Key functionalities:
 * - Text Block Decomposition: Splits raw metadata into Prompt, Negative Prompt, and Parameter sections.
 * - Regex Parameter Extraction: Dynamically identifies key-value pairs in the parameter block.
 * - LoRA Discovery: Scans prompt text for {@code <lora:...>} tags to populate the LoRAs metadata field.
 * - JSON Normalization: Maps common JSON keys (e.g., "cfgscale", "sampler_name") to standard application attributes.
 * - Dimension Parsing: Resolves "Size" strings (e.g., "512x512") into discrete Width and Height attributes.
 */
@Service
public class CommonStrategy implements MetadataStrategy {

    private static final Logger log = LoggerFactory.getLogger(CommonStrategy.class);
    private static final String KEY_MODEL = "Model";
    private static final String KEY_LORAS = "Loras";
    private static final String KEY_DISTILLED_CFG = "Distilled CFG";
    private static final String STEPS_PREFIX = "\nSteps:";

    /** Any run of characters on one line, up to the first closing bracket or brace. */
    private static final Pattern CIVITAI_RESOURCES =
            Pattern.compile("Civitai resources:\\s*\\[[^\\]\\n\\r\\x{85}\\x{2028}\\x{2029}]*+\\]");
    private static final Pattern CIVITAI_METADATA =
            Pattern.compile("Civitai metadata:\\s*\\{[^}\\n\\r\\x{85}\\x{2028}\\x{2029}]*+\\}");

    @Override
    public Map<String, String> parse(String text) {
        if (text == null || text.isBlank()) {
            return new HashMap<>();
        }

        try {
            Map<String, String> results = new HashMap<>();

            String[] parts = text.split("Negative prompt:");
            String positivePrompt = parts[0].trim();
            results.put("Prompt", positivePrompt);

            String remaining = parts.length > 1
                    ? readNegativePrompt(parts[1], results)
                    : splitOffParameters(text, results);

            extractLorasFromText(positivePrompt, results);
            parseCivitaiResources(remaining, results);

            // Clean up embedded JSON structures (e.g. Civitai resources, Civitai metadata) from remaining parameters
            String withoutResources = CIVITAI_RESOURCES.matcher(remaining).replaceAll("");
            readParameters(CIVITAI_METADATA.matcher(withoutResources).replaceAll(""), results);
            mergeDistilledCfg(results);

            return results;
        } catch (Exception e) {
            log.error("Failed to parse standard metadata block", e);
            throw new ApplicationException("System failed to interpret generation parameters from text block.", e);
        }
    }

    /** Stores the negative prompt from what follows its label and returns the parameters after it. */
    private String readNegativePrompt(String afterLabel, Map<String, String> results) {
        String[] negAndParams = afterLabel.split("\nSteps: ");
        results.put("Negative", negAndParams[0].trim());
        if (negAndParams.length > 1) {
            return "Steps: " + negAndParams[1];
        }
        int lastSteps = afterLabel.lastIndexOf(STEPS_PREFIX);
        if (lastSteps == -1) {
            return afterLabel;
        }
        results.put("Negative", afterLabel.substring(0, lastSteps).trim());
        return afterLabel.substring(lastSteps + 1);
    }

    /** For text without a negative prompt: cuts the parameters off the prompt and returns them. */
    private String splitOffParameters(String text, Map<String, String> results) {
        int stepsIndex = text.lastIndexOf(STEPS_PREFIX);
        if (stepsIndex == -1) {
            return text;
        }
        results.put("Prompt", text.substring(0, stepsIndex).trim());
        return text.substring(stepsIndex + 1);
    }

    /**
     * At most one "key: value" pair between commas. Not a regex: one that searches for the key
     * backtracks quadratically on long text without a colon.
     */
    private void readParameters(String parameters, Map<String, String> results) {
        for (String pair : parameters.split(",")) {
            int start = 0;
            while (start < pair.length() && pair.charAt(start) == ':') start++;
            int colon = pair.indexOf(':', start);
            if (colon > start && colon < pair.length() - 1) {
                String lowerKey = pair.substring(start, colon).trim().toLowerCase();
                putParameter(lowerKey, pair.substring(colon + 1).trim(), results);
            }
        }
    }

    private void putParameter(String lowerKey, String value, Map<String, String> results) {
        switch (lowerKey) {
            case "steps" -> results.put("Steps", value);
            case "sampler" -> results.put("Sampler", value);
            case "schedule type", "scheduler" -> results.put("Scheduler", value);
            case "cfg scale", "cfg" -> results.put("CFG", value);
            case "distilled cfg scale", "distilled cfg" -> results.put(KEY_DISTILLED_CFG, value);
            case "seed" -> results.put("Seed", value);
            case "size" -> putSize(value, results);
            case "model" -> results.put(KEY_MODEL, value);
            case "model hash" -> results.put("Model Hash", value);
            case "denoising strength" -> results.put("Denoise", value);
            case "hires upscale" -> results.put("Hires. fix", "Enabled (" + value + "x)");
            case "lora hashes" -> results.putIfAbsent(KEY_LORAS, value);
            default -> {
                // Intentionally ignore unrecognized metadata keys; this switch only
                // maps a known subset of A1111/Forge parameters.
            }
        }
    }

    private void putSize(String value, Map<String, String> results) {
        String[] dim = value.split("x");
        if (dim.length == 2) {
            results.put("Width", dim[0]);
            results.put("Height", dim[1]);
        }
    }

    private void mergeDistilledCfg(Map<String, String> results) {
        if (!results.containsKey(KEY_DISTILLED_CFG)) return;
        String cfg = results.get("CFG");
        String dist = results.get(KEY_DISTILLED_CFG);
        if (cfg != null) {
            results.put("CFG", cfg + " (distilled " + dist + ")");
        } else {
            results.put("CFG", dist + " (distilled)");
        }
        results.remove(KEY_DISTILLED_CFG);
    }

    private void parseCivitaiResources(String text, Map<String, String> results) {
        int idx = text.indexOf("Civitai resources:");
        if (idx == -1) return;

        int startJson = text.indexOf('[', idx);
        if (startJson == -1) return;

        int endJson = endOfArray(text, startJson);
        if (endJson == -1) return;

        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            JsonNode arrayNode = mapper.readTree(text.substring(startJson, endJson));
            if (arrayNode.isArray()) {
                readCivitaiItems(arrayNode, results);
            }
        } catch (Exception e) {
            log.warn("Failed to parse Civitai resources JSON array", e);
        }
    }

    /** The index after the bracket that closes the array opening at start, or -1. */
    private int endOfArray(String text, int start) {
        int bracketCount = 0;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '[') bracketCount++;
            else if (c == ']') {
                bracketCount--;
                if (bracketCount == 0) return i + 1;
            }
        }
        return -1;
    }

    private void readCivitaiItems(JsonNode items, Map<String, String> results) {
        java.util.List<String> loraList = new java.util.ArrayList<>();
        for (JsonNode item : items) {
            String type = item.path("type").asText();
            String modelName = item.path("modelName").asText();

            if ("checkpoint".equalsIgnoreCase(type)) {
                putCheckpoint(modelName, item.path("modelVersionName").asText(), results);
            } else if ("lora".equalsIgnoreCase(type)) {
                double weight = item.path("weight").asDouble(1.0);
                loraList.add("<lora:" + modelName + ":" + weight + ">");
            }
        }

        if (!loraList.isEmpty()) {
            String existing = results.get(KEY_LORAS);
            String added = String.join(", ", loraList);
            results.put(KEY_LORAS, existing == null || existing.isEmpty() ? added : existing + ", " + added);
        }
    }

    private void putCheckpoint(String modelName, String version, Map<String, String> results) {
        String current = results.get(KEY_MODEL);
        if (current != null && !current.isEmpty() && !"-".equals(current)) return;
        boolean named = !version.isEmpty() && !version.equalsIgnoreCase("default");
        results.put(KEY_MODEL, named ? modelName + " (" + version + ")" : modelName);
    }


    @Override
    public void extract(String key, JsonNode value, JsonNode parentNode, Map<String, String> results) {
        try {
            if (!value.isValueNode()) return;
            String text = value.asText().trim();
            if (text.isEmpty()) return;

            switch (key) {
                case "steps" -> results.put("Steps", text);
                case "seed", "noise_seed" -> results.put("Seed", text);
                case "cfg", "cfgscale" -> results.put("CFG", text);
                case "sampler_name" -> results.put("Sampler", text);
                case "scheduler" -> results.put("Scheduler", text);
                case "width" -> putIfSize("Width", text, results);
                case "height" -> putIfSize("Height", text, results);
                case "upscale_by", "upscale_method" -> results.put("Hires. fix", "Enabled (" + text + "x)");
                default -> putByPartialKey(key, text, results);
            }
        } catch (Exception e) {
            log.error("Error during JSON extraction for key: {}", key, e);
        }
    }

    private void putIfSize(String name, String text, Map<String, String> results) {
        if (isValidSize(text)) results.put(name, text);
    }

    private void putByPartialKey(String key, String text, Map<String, String> results) {
        if (key.contains("lora_name")) {
            appendUnique(KEY_LORAS, text, results);
        } else if (key.contains("control_net") || key.contains("controlnet")) {
            appendUnique("ControlNet", text, results);
        }
    }

    private void appendUnique(String name, String text, Map<String, String> results) {
        String existing = results.getOrDefault(name, "");
        if (!existing.contains(text)) {
            results.put(name, existing.isEmpty() ? text : existing + ", " + text);
        }
    }

    private void extractLorasFromText(String prompt, Map<String, String> results) {
        Pattern loraPattern = Pattern.compile(
                "<lora:([^:>]+)(?::([^:>]+))?(?::([^:>]+))?>",
                Pattern.CASE_INSENSITIVE
        );
        Matcher m = loraPattern.matcher(prompt);
        StringBuilder loraBuilder = new StringBuilder();

        while (m.find()) {
            String name = m.group(1);
            String strength = m.group(2);

            if (!loraBuilder.isEmpty()) loraBuilder.append(", ");
            loraBuilder.append("<lora:").append(name);

            if (strength != null) {
                loraBuilder.append(":").append(strength);
            }
            loraBuilder.append(">");
        }

        if (!loraBuilder.isEmpty()) {
            results.put(KEY_LORAS, loraBuilder.toString());
        }
    }

    private boolean isValidSize(String text) {
        try {
            int val = Integer.parseInt(text);
            return val > 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}