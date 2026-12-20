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

            String remaining;
            if (parts.length > 1) {
                String[] negAndParams = parts[1].split("\nSteps: ");
                results.put("Negative", negAndParams[0].trim());
                if (negAndParams.length > 1) {
                    remaining = "Steps: " + negAndParams[1];
                } else {
                    int lastSteps = parts[1].lastIndexOf(STEPS_PREFIX);
                    if (lastSteps != -1) {
                        results.put("Negative", parts[1].substring(0, lastSteps).trim());
                        remaining = parts[1].substring(lastSteps + 1);
                    } else {
                        remaining = parts[1];
                    }
                }
            } else {
                int stepsIndex = text.lastIndexOf(STEPS_PREFIX);
                if (stepsIndex != -1) {
                    results.put("Prompt", text.substring(0, stepsIndex).trim());
                    remaining = text.substring(stepsIndex + 1);
                } else {
                    remaining = text;
                }
            }

            extractLorasFromText(positivePrompt, results);
            parseCivitaiResources(remaining, results);

            // Clean up embedded JSON structures (e.g. Civitai resources, Civitai metadata) from remaining parameters
            String cleanRemaining = remaining.replaceAll("Civitai resources:\\s*\\[.*?\\]", "")
                                            .replaceAll("Civitai metadata:\\s*\\{.*?\\}", "");

            // At most one "key: value" pair between commas. Not a regex: one that searches for the key
            // backtracks quadratically on long text without a colon.
            for (String pair : cleanRemaining.split(",")) {
                int start = 0;
                while (start < pair.length() && pair.charAt(start) == ':') start++;
                int colon = pair.indexOf(':', start);
                boolean hasKeyAndValue = colon > start && colon < pair.length() - 1;
                if (!hasKeyAndValue) continue;

                String lowerKey = pair.substring(start, colon).trim().toLowerCase();
                String value = pair.substring(colon + 1).trim();

                switch (lowerKey) {
                    case "steps" -> results.put("Steps", value);
                    case "sampler" -> results.put("Sampler", value);
                    case "schedule type", "scheduler" -> results.put("Scheduler", value);
                    case "cfg scale", "cfg" -> results.put("CFG", value);
                    case "distilled cfg scale", "distilled cfg" -> results.put(KEY_DISTILLED_CFG, value);
                    case "seed" -> results.put("Seed", value);
                    case "size" -> {
                        String[] dim = value.split("x");
                        if (dim.length == 2) {
                            results.put("Width", dim[0]);
                            results.put("Height", dim[1]);
                        }
                    }
                    case "model" -> results.put(KEY_MODEL, value);
                    case "model hash" -> results.put("Model Hash", value);
                    case "denoising strength" -> results.put("Denoise", value);
                    case "hires upscale" -> results.put("Hires. fix", "Enabled (" + value + "x)");
                    case "lora hashes" -> {
                        if (!results.containsKey(KEY_LORAS)) {
                            results.put(KEY_LORAS, value);
                        }
                    }
                    default -> {
                        // Intentionally ignore unrecognized metadata keys; this switch only
                        // maps a known subset of A1111/Forge parameters.
                    }
                }
            }

            if (results.containsKey(KEY_DISTILLED_CFG)) {
                String cfg = results.get("CFG");
                String dist = results.get(KEY_DISTILLED_CFG);
                if (cfg != null) {
                    results.put("CFG", cfg + " (distilled " + dist + ")");
                } else {
                    results.put("CFG", dist + " (distilled)");
                }
                results.remove(KEY_DISTILLED_CFG);
            }

            return results;
        } catch (Exception e) {
            log.error("Failed to parse standard metadata block", e);
            throw new ApplicationException("System failed to interpret generation parameters from text block.", e);
        }
    }

    private void parseCivitaiResources(String text, Map<String, String> results) {
        int idx = text.indexOf("Civitai resources:");
        if (idx == -1) return;

        int startJson = text.indexOf('[', idx);
        if (startJson == -1) return;

        int bracketCount = 0;
        int endJson = -1;
        for (int i = startJson; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '[') bracketCount++;
            else if (c == ']') {
                bracketCount--;
                if (bracketCount == 0) {
                    endJson = i + 1;
                    break;
                }
            }
        }

        if (endJson != -1) {
            String jsonStr = text.substring(startJson, endJson);
            try {
                com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
                JsonNode arrayNode = mapper.readTree(jsonStr);
                if (arrayNode.isArray()) {
                    java.util.List<String> loraList = new java.util.ArrayList<>();
                    for (JsonNode item : arrayNode) {
                        String type = item.path("type").asText();
                        String modelName = item.path("modelName").asText();
                        String version = item.path("modelVersionName").asText();

                        if ("checkpoint".equalsIgnoreCase(type)) {
                            if (!results.containsKey(KEY_MODEL) || results.get(KEY_MODEL).isEmpty() || "-".equals(results.get(KEY_MODEL))) {
                                String fullModel = modelName;
                                if (!version.isEmpty() && !version.equalsIgnoreCase("default")) {
                                    fullModel += " (" + version + ")";
                                }
                                results.put(KEY_MODEL, fullModel);
                            }
                        } else if ("lora".equalsIgnoreCase(type)) {
                            double weight = item.path("weight").asDouble(1.0);
                            String loraStr = "<lora:" + modelName + ":" + weight + ">";
                            loraList.add(loraStr);
                        }
                    }

                    if (!loraList.isEmpty()) {
                        String existing = results.get(KEY_LORAS);
                        if (existing == null || existing.isEmpty()) {
                            results.put(KEY_LORAS, String.join(", ", loraList));
                        } else {
                            results.put(KEY_LORAS, existing + ", " + String.join(", ", loraList));
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("Failed to parse Civitai resources JSON array", e);
            }
        }
    }


    @Override
    public void extract(String key, JsonNode value, JsonNode parentNode, Map<String, String> results) {
        try {
            if (!value.isValueNode()) return;
            String text = value.asText().trim();
            if (text.isEmpty()) return;

            if (key.equals("steps")) results.put("Steps", text);
            else if (key.equals("seed") || key.equals("noise_seed")) results.put("Seed", text);
            else if (key.equals("cfg") || key.equals("cfgscale")) results.put("CFG", text);
            else if (key.equals("sampler_name")) results.put("Sampler", text);
            else if (key.equals("scheduler")) results.put("Scheduler", text);

            else if (key.equals("width")) {
                if (isValidSize(text)) results.put("Width", text);
            } else if (key.equals("height")) {
                if (isValidSize(text)) results.put("Height", text);
            } else if (key.contains("lora_name")) {
                String existing = results.getOrDefault(KEY_LORAS, "");
                if (!existing.contains(text)) {
                    results.put(KEY_LORAS, existing.isEmpty() ? text : existing + ", " + text);
                }
            } else if (key.equals("upscale_by") || key.equals("upscale_method")) {
                results.put("Hires. fix", "Enabled (" + text + "x)");
            } else if (key.contains("control_net") || key.contains("controlnet")) {
                String existing = results.getOrDefault("ControlNet", "");
                if (!existing.contains(text)) {
                    results.put("ControlNet", existing.isEmpty() ? text : existing + ", " + text);
                }
            }
        } catch (Exception e) {
            log.error("Error during JSON extraction for key: {}", key, e);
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