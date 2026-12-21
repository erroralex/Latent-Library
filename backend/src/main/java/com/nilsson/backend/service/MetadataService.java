package com.nilsson.backend.service;

import com.drew.imaging.ImageMetadataReader;
import com.drew.metadata.Directory;
import com.drew.metadata.Metadata;
import com.drew.metadata.Tag;
import com.drew.metadata.exif.ExifDirectoryBase;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nilsson.backend.exception.ResourceNotFoundException;
import com.nilsson.backend.strategy.ComfyUIStrategy;
import com.nilsson.backend.strategy.MetadataStrategy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.util.*;

/**
 * Service for extracting, parsing, and interpreting technical metadata embedded within AI-generated images.
 * <p>
 * This service implements a multi-stage extraction pipeline designed to handle the diverse and
 * often non-standard ways AI generation tools store metadata. It supports standard EXIF/IPTC
 * data as well as custom PNG chunks and User Comments used by tools like Automatic1111,
 * ComfyUI, InvokeAI, NovelAI, and SwarmUI.
 * <p>
 * Key Responsibilities:
 * <ul>
 *   <li><b>Metadata Discovery:</b> Scans image files for known metadata locations (EXIF, PNG chunks, UserComments)
 *   and identifies the most relevant data block.</li>
 *   <li><b>Tool-Specific Parsing:</b> Utilizes a Strategy pattern to correctly interpret metadata from
 *   different AI software ecosystems (e.g., ComfyUI's graph-based JSON vs. A1111's key-value text).</li>
 *   <li><b>Physical Attribute Extraction:</b> Retrieves image dimensions and file size using low-level
 *   ImageIO and MetadataExtractor libraries.</li>
 *   <li><b>Normalization:</b> Transforms raw, tool-specific parameters into a standardized format
 *   suitable for database indexing and frontend display.</li>
 * </ul>
 */
@Service
public class MetadataService {

    private static final Logger logger = LoggerFactory.getLogger(MetadataService.class);
    private static final String KEY_PROMPT = "Prompt";
    private static final String KEY_SOFTWARE = "Software";
    private static final String UNKNOWN = "Unknown";
    private static final String PNG_PARAMETERS = "parameters: ";
    private static final String STEPS_PREFIX = "Steps:";
    private static final String JSON_FIELD_PROMPT = "prompt";
    private static final String SOFTWARE_COMFYUI = "ComfyUI";
    private static final String UNICODE_NAME = "UNICODE\0";

    private final ObjectMapper mapper = new ObjectMapper()
            .configure(JsonParser.Feature.ALLOW_NON_NUMERIC_NUMBERS, true)
            .configure(JsonParser.Feature.ALLOW_COMMENTS, true);

    private final List<MetadataStrategy> jsonStrategies;
    private final TextParamsParser textParamsParser;

    public MetadataService(List<MetadataStrategy> jsonStrategies, TextParamsParser textParamsParser) {
        this.jsonStrategies = jsonStrategies;
        this.textParamsParser = textParamsParser;
    }

    public String getRawMetadata(File file) {
        return findBestMetadataChunk(file);
    }

    public Map<String, String> getExtractedData(File file) {
        if (file == null || !file.exists()) {
            throw new ResourceNotFoundException("Image file", file != null ? file.getAbsolutePath() : "null");
        }

        Map<String, String> results = new HashMap<>();

        extractPhysicalDimensions(file, results);
        extractFileSize(file, results);
        String rawData = findBestMetadataChunk(file);
        results.putAll(processRawMetadata(rawData));

        return results;
    }

    public Map<String, String> processRawMetadata(String rawData) {
        Map<String, String> results = new HashMap<>();

        if (rawData == null || rawData.isEmpty()) {
            results.put(KEY_PROMPT, "No metadata found in this image.");
            return results;
        }

        results.put("Raw", rawData);
        String trimmed = rawData.trim();

        if (trimmed.startsWith("{") ||
                (trimmed.startsWith("\"") && trimmed.contains("\"" + JSON_FIELD_PROMPT + "\""))) {
            parseJsonMetadata(trimmed, results);
        } else if (rawData.contains(STEPS_PREFIX) &&
                (rawData.contains("Sampler:") || rawData.contains("Schedule type:"))) {
            results.putAll(textParamsParser.parse(rawData));
            results.put(KEY_SOFTWARE, "A1111 / Forge");
        } else {
            results.put(KEY_PROMPT, rawData);
            results.put(KEY_SOFTWARE, UNKNOWN);
        }

        return results;
    }

    private void extractFileSize(File file, Map<String, String> results) {
        if (file == null || !file.exists()) return;
        long bytes = file.length();
        String sizeStr;
        if (bytes < 1024) {
            sizeStr = bytes + " B";
        } else if (bytes < 1024 * 1024) {
            sizeStr = new DecimalFormat("#.##").format(bytes / 1024.0) + " KB";
        } else {
            sizeStr = new DecimalFormat("#.##").format(bytes / (1024.0 * 1024.0)) + " MB";
        }
        results.put("FileSize", sizeStr);
    }

    /** Width and height as far as they have been read. */
    private static final class Dimensions {
        private int width;
        private int height;
    }

    private void extractPhysicalDimensions(File file, Map<String, String> results) {
        if (file == null || !file.exists()) return;

        Dimensions size = new Dimensions();
        readTagDimensions(file, size);
        readImageDimensions(file, size);

        if (size.width > 0 && size.height > 0) {
            results.put("Resolution", size.width + "x" + size.height);
        }
    }

    private void readTagDimensions(File file, Dimensions size) {
        try {
            Metadata metadata = ImageMetadataReader.readMetadata(file);
            for (Directory directory : metadata.getDirectories()) {
                for (Tag tag : directory.getTags()) {
                    applyDimensionTag(tag, size);
                }
            }
        } catch (Exception e) {
            logger.debug("Failed to read metadata using ImageMetadataReader for {}: {}", file.getName(), e.getMessage());
        }
    }

    private void applyDimensionTag(Tag tag, Dimensions size) {
        String name = tag.getTagName().toLowerCase();
        String desc = tag.getDescription();
        if (desc == null || desc.isEmpty()) return;
        if (name.contains("thumbnail") || name.contains("resolution")) return;

        String valStr = desc.split(" ")[0];
        if (!valStr.matches("\\d+")) return;

        int val = Integer.parseInt(valStr);
        if (val <= 0) return;

        if (name.contains("width") && val > size.width) size.width = val;
        if (name.contains("height") && val > size.height) size.height = val;
    }

    /** What ImageIO reports takes the place of what the tags say. */
    private void readImageDimensions(File file, Dimensions size) {
        try (ImageInputStream in = ImageIO.createImageInputStream(file)) {
            if (in == null) return;
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (readers.hasNext()) {
                ImageReader reader = readers.next();
                try {
                    reader.setInput(in);
                    size.width = reader.getWidth(0);
                    size.height = reader.getHeight(0);
                } finally {
                    reader.dispose();
                }
            }
        } catch (Exception e) {
            logger.debug("Failed to read dimensions using ImageIO for {}: {}", file.getName(), e.getMessage());
        }
    }

    private String findBestMetadataChunk(File file) {
        if (file == null || !file.exists()) {
            return null;
        }

        String bestChunk = null;
        int bestScore = -1;

        for (String chunk : findMetadataChunks(file)) {
            int score = scoreChunk(chunk);
            if (score > bestScore) {
                bestScore = score;
                bestChunk = chunk;
            }
        }

        return bestChunk;
    }

    /** The tag texts that may hold generation parameters. */
    private List<String> findMetadataChunks(File file) {
        List<String> candidates = new ArrayList<>();
        try {
            Metadata metadata = ImageMetadataReader.readMetadata(file);
            for (Directory directory : metadata.getDirectories()) {
                for (Tag tag : directory.getTags()) {
                    String chunk = toChunk(tag.getTagName().toLowerCase(), describe(directory, tag));
                    if (chunk != null) candidates.add(chunk);
                }
            }
        } catch (Exception e) {
            logger.debug("Failed to extract metadata chunks for {}: {}", file.getName(), e.getMessage());
        }
        return candidates;
    }

    private String toChunk(String tagName, String text) {
        if (text == null) return null;
        // A PNG text chunk is described as "keyword: value"; A1111's keyword is not the prompt.
        String desc = text.startsWith(PNG_PARAMETERS) ? text.substring(PNG_PARAMETERS.length()) : text;
        if (tagName.contains("parameters") || tagName.contains("user comment") || desc.contains(STEPS_PREFIX)) {
            return desc;
        }
        int braceIndex = desc.indexOf('{');
        return braceIndex == -1 ? null : desc.substring(braceIndex).trim();
    }

    /**
     * The tag's text. The library reads every "UNICODE" user comment as UTF-16LE, which damages
     * big endian ones (A1111 writes those), so they are decoded here. The order is told from the
     * text itself: Latin characters have their zero byte first in big endian.
     */
    private String describe(Directory directory, Tag tag) {
        if (directory instanceof ExifDirectoryBase && tag.getTagType() == ExifDirectoryBase.TAG_USER_COMMENT) {
            byte[] comment = directory.getByteArray(tag.getTagType());
            if (comment != null && isBigEndianUnicode(comment)) {
                int start = UNICODE_NAME.length();
                String text = new String(comment, start, comment.length - start, StandardCharsets.UTF_16BE);
                return text.replaceFirst("^\uFEFF", "").trim();
            }
        }
        return tag.getDescription();
    }

    private boolean isBigEndianUnicode(byte[] comment) {
        if (!new String(comment, StandardCharsets.ISO_8859_1).startsWith(UNICODE_NAME)) return false;
        int balance = 0;
        for (int i = UNICODE_NAME.length(); i < comment.length; i++) {
            if (comment[i] == 0) balance += (i - UNICODE_NAME.length()) % 2 == 0 ? 1 : -1;
        }
        return balance > 0;
    }

    private int scoreChunk(String chunk) {
        if (chunk == null) return 0;
        if (chunk.contains("sui_image_params")) return 100;
        if (chunk.matches("(?s).*\\{\\s*\"\\d+\"\\s*:\\s*\\{.*")) return 90;
        if (chunk.contains(STEPS_PREFIX) && chunk.contains("Sampler:")) return 80;
        if (chunk.contains("\"nodes\"") && chunk.contains("\"links\"")) return 10;
        return 0;
    }

    private void parseJsonMetadata(String json, Map<String, String> results) {
        try {
            JsonNode root = mapper.readTree(cleanJson(json));

            String software = detectSoftware(root);
            results.put(KEY_SOFTWARE, software);

            findKeysRecursively(root, results, software);

            if (!results.containsKey(KEY_PROMPT) || results.get(KEY_PROMPT).isEmpty()) {
                results.put(KEY_PROMPT, findLongestText(root));
            }
        } catch (Exception e) {
            logger.warn("JSON parsing error for provided metadata: {}", e.getMessage());
            results.put(KEY_PROMPT, "Error parsing JSON: " + e.getMessage());
        }
    }

    /** Drops what follows the last brace, and the quotes around a JSON block stored as a string. */
    private String cleanJson(String json) {
        String cleanJson = json;

        int lastBrace = cleanJson.lastIndexOf('}');
        if (lastBrace != -1 && lastBrace < cleanJson.length() - 1) {
            cleanJson = cleanJson.substring(0, lastBrace + 1);
        }

        if (cleanJson.startsWith("\"")) {
            cleanJson = cleanJson
                    .substring(1, cleanJson.length() - 1)
                    .replace("\\\"", "\"");
        }
        return cleanJson;
    }

    private String detectSoftware(JsonNode root) {
        if (root.has("sui_image_params")) return "SwarmUI";
        if (root.has("meta") && root.get("meta").has("invokeai_metadata")) return "InvokeAI";
        if (root.has("uc")) return "NovelAI";
        if (hasComfyPrompt(root)) return SOFTWARE_COMFYUI;

        Iterator<String> keys = root.fieldNames();
        if (!keys.hasNext()) return UNKNOWN;
        String firstKey = keys.next();
        if (isApiNode(firstKey, root)) return SOFTWARE_COMFYUI;
        return root.has("nodes") && root.has("links") ? "ComfyUI (Workflow)" : UNKNOWN;
    }

    private boolean hasComfyPrompt(JsonNode root) {
        if (!root.has(JSON_FIELD_PROMPT) || !root.get(JSON_FIELD_PROMPT).isObject()) return false;
        JsonNode promptNode = root.get(JSON_FIELD_PROMPT);
        Iterator<String> promptKeys = promptNode.fieldNames();
        return promptKeys.hasNext() && isApiNode(promptKeys.next(), promptNode);
    }

    private boolean isApiNode(String key, JsonNode parent) {
        return key.matches("\\d+") && parent.get(key).has("class_type");
    }

    private void findKeysRecursively(JsonNode node, Map<String, String> results, String software) {
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();

                for (MetadataStrategy strategy : jsonStrategies) {
                    if (software.contains(SOFTWARE_COMFYUI) && !(strategy instanceof ComfyUIStrategy)) {
                        continue;
                    }
                    strategy.extract(
                            entry.getKey().toLowerCase(),
                            entry.getValue(),
                            node,
                            results
                    );
                }

                findKeysRecursively(entry.getValue(), results, software);
            }
        } else if (!node.isObject() && node.isArray()) {
            for (JsonNode child : node) {
                findKeysRecursively(child, results, software);
            }
        }
    }

    private String findLongestText(JsonNode node) {
        final String[] longest = {"No descriptive prompt found"};
        node.findValues("text").forEach(v -> {
            String val = v.asText();
            if (val.length() > longest[0].length() && !val.contains("{")) {
                longest[0] = val;
            }
        });
        return longest[0];
    }
}
