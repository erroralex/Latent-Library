package com.nilsson.backend.strategy;

import com.fasterxml.jackson.databind.JsonNode;
import com.nilsson.backend.exception.ApplicationException;
import com.nilsson.backend.service.UserDataManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Advanced metadata extraction strategy for ComfyUI, implementing a sophisticated graph-traversal
 * algorithm to resolve generation parameters from node-based architectures.
 * <p>
 * This strategy is designed to handle both the "UI Schema" (exported workflows) and the
 * "API Schema" (execution graphs). It recursively traces connections between nodes to
 * accurately identify:
 * <ul>
 *   <li><b>Core Parameters:</b> Steps, Seed, CFG, Sampler, and Scheduler, even when
 *   dynamically linked via primitive or utility nodes.</li>
 *   <li><b>Prompts:</b> Traces positive and negative conditioning back to their source
 *   CLIPTextEncode or custom text nodes, handling concatenations and reroutes.</li>
 *   <li><b>Models & LoRAs:</b> Identifies checkpoints and LoRAs from specialized loader
 *   nodes and embedded prompt tags (e.g., {@code <lora:name:strength>}).</li>
 *   <li><b>Custom Nodes:</b> Integrates with user-defined node types for specialized
 *   metadata extraction (e.g., custom prompt or LoRA stack loaders).</li>
 * </ul>
 * The strategy employs extensive filtering to ignore utility nodes (reroutes, switches, pipes)
 * and focuses on the primary generation path to ensure high-quality metadata extraction.
 */
@Service
public class ComfyUIStrategy implements MetadataStrategy {

    private static final Logger log = LoggerFactory.getLogger(ComfyUIStrategy.class);

    private final UserDataManager userDataManager;

    @Autowired
    public ComfyUIStrategy(@Lazy UserDataManager userDataManager) {
        this.userDataManager = userDataManager;
    }

    public ComfyUIStrategy() {
        this.userDataManager = null;
    }

    private static final String CLASS_TYPE = "class_type";
    private static final String INPUTS = "inputs";
    private static final String WIDGETS_VALUES = "widgets_values";
    private static final String WIDGET = "widget";
    private static final String VALUE = "value";
    private static final String VALUE_CAPITALIZED = "Value";
    private static final String TITLE = "title";
    private static final String META = "_meta";
    private static final String EXTRA = "extra";
    private static final String STRING = "string";
    private static final String CONCAT = "concat";
    private static final String PROMPT = "prompt";
    private static final String NEGATIVE = "negative";
    private static final String STEPS = "steps";
    private static final String SAMPLER = "sampler";
    private static final String SAMPLER_NAME = "sampler_name";
    private static final String SCHEDULER = "scheduler";
    private static final String NOISE_SEED = "noise_seed";
    private static final String GUIDANCE = "guidance";
    private static final String STRENGTH = "strength";
    private static final String LORA_STACK = "lora_stack";
    private static final String CLOWNSHARK = "clownshark";
    private static final String DETAILER = "detailer";
    private static final String UPSCALE = "upscale";
    private static final String PREVIEW = "preview";
    private static final String STRING_REPLACE = "stringreplace";
    private static final String DYNAMIC_CONCAT = "dynamicpromptconcatenate";

    private static final String KEY_PROMPT = "Prompt";
    private static final String KEY_NEGATIVE = "Negative";
    private static final String KEY_STEPS = "Steps";
    private static final String KEY_SAMPLER = "Sampler";
    private static final String KEY_SCHEDULER = "Scheduler";
    private static final String KEY_LORAS = "Loras";
    private static final String API_GRAPH_ANALYZED = "_api_graph_analyzed";
    private static final String LOCK_CORE_PARAMS = "_lock_core_params";
    private static final String ACTIVE_SAMPLER_ID = "_active_sampler_id";

    /** Inputs tried in turn on a node that passes conditioning or text on; "" matches any. */
    private static final List<String> RELAY_INPUTS = List.of("conditioning", "average", STRING, "text", "");

    private static final Set<String> VALID_EXTENSIONS = Set.of(
            ".safetensors", ".ckpt", ".gguf", ".pt", ".pth", ".bin"
    );

    private static final Set<String> IGNORED_FILENAME_PATTERNS = Set.of(
            UPSCALE, "esrgan", "controlnet", "ipadapter", "faceid", "adapter",
            "clip", "vae", PREVIEW, "t5", "encoder", "refiner",
            "bbox", "yolo", "ultralytics", "mediapipe", "segs", DETAILER, "mask", "inpaint"
    );

    private static final Set<String> ALLOWED_MODEL_NODE_TYPES = Set.of(
            "checkpoint", "unet", "loader", "lora"
    );

    private static final Set<String> IGNORED_MODEL_NODE_TYPES = Set.of(
            "preprocessor", DETAILER, "output", "save image", "preview image",
            "save", PREVIEW, "detector", "mask"
    );

    private static final Set<String> SAMPLER_KEYWORDS = Set.of(
            "euler", "heun", "dpm", "lms", "ddim", "uni_pc", "lcm",
            "multistep", "singlestep", CLOWNSHARK
    );

    private static final Set<String> SCHEDULER_KEYWORDS = Set.of(
            "normal", "karras", "exponential", "sgm", "simple", "beta",
            "ddim", "standard", "linear", "uniform", "gpu",
            "polyexponential", "automatic"
    );

    private static final Set<String> IGNORED_PROMPT_TEXTS = Set.of(
            "fixed", "increment", "decrement", "randomize", "random", "reproduce",
            "enable", "disable", "on", "off", "center", "resize", "crop",
            "Select Wildcard", "Full Cache", "Preserve", "Baked/Default",
            "auto", "bf16", "undefined", "null"
    );

    private static final Set<String> PASSTHROUGH_TYPES = Set.of(
            "reroute", "switch", "pipe", "bus", "node", "wifi",
            "set", "get", "any", "showtext", "pysssss",
            STRING_REPLACE, "wildcard"
    );

    private static final Set<String> OUTPUT_NODE_TYPES = Set.of(
            "save image", "preview image", "saveimage", "previewimage",
            "video save", "save", PREVIEW, "image save"
    );

    /** Longest chain of links that is followed. */
    private static final int MAX_DEPTH = 50;

    /** Most links one search follows. Shared inputs would otherwise multiply the paths to walk. */
    private static final int MAX_VISITS = 10_000;

    private static final Pattern LORA_TAG_PATTERN =
            Pattern.compile("<lora:([^:>]++)(?::([^:>]++))?+[^>]*+>");

    @Override
    public void extract(String key, JsonNode value, JsonNode parentNode, Map<String, String> results) {
        try {
            if (key.equalsIgnoreCase("nodes") && value.isArray()) {
                processNodes(value, parentNode.get("links"), results);
                if (parentNode.has(EXTRA) && parentNode.get(EXTRA).has("seed_widgets")) {
                    processGlobalSeedMap(parentNode.get(EXTRA).get("seed_widgets"), value, results);
                }
            } else if (key.equals("api_nodes") && value.isObject()) {
                analyzeApiGraph(value, results);
            } else if (isNodeId(key) && value.has(CLASS_TYPE) && value.has(INPUTS)) {
                if (!results.containsKey(API_GRAPH_ANALYZED)) {
                    analyzeApiGraph(parentNode, results);
                }
            } else if (key.equalsIgnoreCase(INPUTS) && value.isObject()) {
                boolean skipCoreParams = results.containsKey(API_GRAPH_ANALYZED);
                processInputsBlock(value, parentNode, results, skipCoreParams);
            }
        } catch (Exception e) {
            log.error("Internal strategy error during ComfyUI graph navigation for key: {}", key, e);
            throw new ApplicationException("System failed to navigate ComfyUI generation graph.", e);
        }
    }

    private void analyzeApiGraph(JsonNode root, Map<String, String> results) {
        processApiWorkflow(root, results);
        results.put(API_GRAPH_ANALYZED, "true");
        results.put(LOCK_CORE_PARAMS, "true");
    }

    private boolean isNodeId(String key) {
        return key.matches("\\d+");
    }

    /**
     * One search through the links of a workflow. Workflows can contain loops, so a node already
     * on the current path is not entered again.
     */
    private static final class Walk {
        private final Set<JsonNode> path = Collections.newSetFromMap(new IdentityHashMap<>());
        private int visitsLeft = MAX_VISITS;

        Walk(JsonNode start) {
            path.add(start);
        }

        boolean enter(JsonNode node) {
            if (visitsLeft <= 0 || !path.add(node)) return false;
            visitsLeft--;
            return true;
        }

        void leave(JsonNode node) {
            path.remove(node);
        }
    }

    /** The nodes of a UI workflow by id, and for each link id the node it starts at. */
    private record Graph(Map<Integer, JsonNode> nodes, Map<Integer, Integer> links) {

        /** The node that feeds this input, or null if it is not linked to a known node. */
        JsonNode source(JsonNode input) {
            if (!input.has("link") || input.get("link").isNull()) return null;
            int linkId = input.get("link").asInt();
            return links.containsKey(linkId) ? nodes.get(links.get(linkId)) : null;
        }
    }

    /** The sampler taken to have made the image, and its step count. */
    private record Sampler(JsonNode node, long steps) {
        static final Sampler NONE = new Sampler(null, -1);
    }

    /** What one pass over an API graph found. */
    private record ApiScan(Sampler sampler, double fluxGuidance, String directScheduler) {
    }

    private void processApiWorkflow(JsonNode root, Map<String, String> results) {
        ApiScan scan = scanApiNodes(root, results);
        JsonNode bestSampler = scan.sampler().node();
        if (bestSampler == null) return;

        results.put(KEY_STEPS, String.valueOf(scan.sampler().steps()));

        long seed = resolveApiSeed(bestSampler, root);
        if (seed > -1) results.put("Seed", String.valueOf(seed));

        putCfg(results, resolveApiCfg(bestSampler, root), scan.fluxGuidance());

        String sampler = resolveApiSampler(bestSampler, root);
        String scheduler = resolveApiScheduler(bestSampler, root);
        if (scheduler == null) scheduler = scan.directScheduler();
        putSamplerAndScheduler(results, sampler, scheduler);
    }

    private ApiScan scanApiNodes(JsonNode root, Map<String, String> results) {
        Sampler best = Sampler.NONE;
        double fluxGuidance = -1;
        String directScheduler = null;

        Iterator<Map.Entry<String, JsonNode>> fields = root.fields();
        while (fields.hasNext()) {
            JsonNode node = fields.next().getValue();
            String type = getNodeType(node).toLowerCase();

            double guidance = readApiInputs(node, type, root, results);
            if (guidance > -1) fluxGuidance = guidance;

            String scheduler = schedulerOfNode(node, type);
            if (scheduler != null) directScheduler = scheduler;

            long steps = apiSamplerSteps(node, type, root);
            if (steps > best.steps()) best = new Sampler(node, steps);
        }
        return new ApiScan(best, fluxGuidance, directScheduler);
    }

    /** Reads the node's own inputs and returns its guidance, or -1. */
    private double readApiInputs(JsonNode node, String type, JsonNode root, Map<String, String> results) {
        if (!node.has(INPUTS)) return -1;
        processInputsBlock(node.get(INPUTS), node, results, false);
        double guidance = resolveFloatParamRecursive(node, GUIDANCE, root);
        if (type.contains("power lora loader")) {
            extractPowerLoras(node.get(INPUTS), results);
        }
        return guidance;
    }

    private String schedulerOfNode(JsonNode node, String type) {
        if (!type.contains(SCHEDULER) || !node.has(INPUTS)) return null;
        JsonNode value = node.get(INPUTS).get(SCHEDULER);
        return value != null && value.isTextual() ? value.asText() : null;
    }

    private long apiSamplerSteps(JsonNode node, String type, JsonNode root) {
        if (type.contains("samplercustom")) {
            JsonNode sigmasNode = getLinkedNodeApi(node, "sigmas", root);
            return sigmasNode == null ? -1 : resolveNumericParamRecursive(sigmasNode, STEPS, root);
        }
        if (type.contains(SAMPLER) && !type.contains(DETAILER) && !type.contains(UPSCALE)) {
            return resolveNumericParamRecursive(node, STEPS, root);
        }
        return -1;
    }

    private long resolveApiSeed(JsonNode sampler, JsonNode root) {
        long seed = resolveNumericParamRecursive(sampler, "seed", root);
        if (seed == -1) seed = resolveNumericParamRecursive(sampler, NOISE_SEED, root);
        if (seed == -1) {
            JsonNode noiseNode = getLinkedNodeApi(sampler, "noise", root);
            if (noiseNode != null) seed = resolveNumericParamRecursive(noiseNode, NOISE_SEED, root);
        }
        return seed;
    }

    private double resolveApiCfg(JsonNode sampler, JsonNode root) {
        double cfg = resolveFloatParamRecursive(sampler, "cfg", root);
        if (cfg == -1) {
            JsonNode guiderNode = getLinkedNodeApi(sampler, "guider", root);
            if (guiderNode != null) cfg = resolveFloatParamRecursive(guiderNode, "cfg", root);
        }
        return cfg;
    }

    private String resolveApiSampler(JsonNode sampler, JsonNode root) {
        String name = resolveStringParamRecursive(sampler, SAMPLER_NAME, root);
        if (name == null) {
            JsonNode samplerNode = getLinkedNodeApi(sampler, SAMPLER, root);
            if (samplerNode != null) name = resolveStringParamRecursive(samplerNode, SAMPLER_NAME, root);
        }
        return name;
    }

    private String resolveApiScheduler(JsonNode sampler, JsonNode root) {
        String scheduler = resolveStringParamRecursive(sampler, SCHEDULER, root);
        if (scheduler == null) {
            JsonNode sigmasNode = getLinkedNodeApi(sampler, "sigmas", root);
            if (sigmasNode != null) scheduler = resolveStringParamRecursive(sigmasNode, SCHEDULER, root);
        }
        return scheduler;
    }

    private void putCfg(Map<String, String> results, double cfg, double fluxGuidance) {
        if (cfg > -1) {
            String cfgStr = formatDecimal(cfg);
            if (fluxGuidance > -1) cfgStr += " (distilled " + formatDecimal(fluxGuidance) + ")";
            results.put("CFG", cfgStr);
        }
    }

    private void putSamplerAndScheduler(Map<String, String> results, String sampler, String scheduler) {
        if (sampler != null) results.put(KEY_SAMPLER, sampler);
        if (scheduler != null) results.put(KEY_SCHEDULER, scheduler);
    }

    private void processNodes(JsonNode nodes, JsonNode links, Map<String, String> results) {
        Map<Integer, Integer> linkMap = buildLinkMap(links);
        Graph graph = new Graph(buildNodeMap(nodes), linkMap);

        Sampler best = findConnectedSampler(nodes, graph);
        if (best.node() == null) best = findLooseSampler(nodes, graph);

        double fluxGuidance = readModelsAndGuidance(nodes, graph, results);

        if (best.node() != null) {
            applySampler(best, fluxGuidance, graph, results);
        } else {
            readPromptNodes(nodes, results);
        }
    }

    /** The sampler with the most steps among those that feed an active output node. */
    private Sampler findConnectedSampler(JsonNode nodes, Graph graph) {
        Sampler best = Sampler.NONE;
        for (JsonNode node : nodes) {
            if (isActiveOutput(node)) {
                JsonNode sourceSampler = traceBackToSampler(node, graph, new Walk(node), 0);
                if (sourceSampler != null) {
                    long steps = samplerSteps(sourceSampler, graph);
                    if (steps <= 0) steps = 20;

                    if (steps > best.steps() || best.node() == null) {
                        best = new Sampler(sourceSampler, steps);
                    }
                }
            }
        }
        return best;
    }

    private boolean isActiveOutput(JsonNode node) {
        String type = getNodeType(node).toLowerCase();
        return OUTPUT_NODE_TYPES.stream().anyMatch(type::contains) && isNodeActive(node);
    }

    /** The fallback when no sampler leads to an output: the active one with the most steps. */
    private Sampler findLooseSampler(JsonNode nodes, Graph graph) {
        Sampler best = Sampler.NONE;
        for (JsonNode node : nodes) {
            if (isNodeActive(node) && isLooseSamplerType(getNodeType(node).toLowerCase())) {
                long steps = samplerSteps(node, graph);
                if (steps > best.steps()) best = new Sampler(node, steps);
            }
        }
        return best;
    }

    private boolean isSamplerType(String type) {
        return (type.contains(SAMPLER) || type.contains(CLOWNSHARK))
                && !type.contains(DETAILER) && !type.contains(UPSCALE);
    }

    private boolean isLooseSamplerType(String type) {
        return isSamplerType(type) && !type.contains("refiner");
    }

    private long samplerSteps(JsonNode sampler, Graph graph) {
        long steps = resolveNumericParam(sampler, STEPS, graph);
        return steps == -1 ? extractStepsFromWidgets(sampler.get(WIDGETS_VALUES)) : steps;
    }

    /** Collects models and LoRAs from the active nodes and returns the Flux guidance, or -1. */
    private double readModelsAndGuidance(JsonNode nodes, Graph graph, Map<String, String> results) {
        double fluxGuidance = -1;
        for (JsonNode node : nodes) {
            if (isNodeActive(node)) {
                String type = getNodeType(node).toLowerCase();
                if (type.contains(GUIDANCE) || type.contains("guider")) {
                    double guidance = resolveFloatParam(node, GUIDANCE, graph);
                    if (guidance > -1) fluxGuidance = guidance;
                }
                readModels(node, type, results);
            }
        }
        return fluxGuidance;
    }

    private void readModels(JsonNode node, String type, Map<String, String> results) {
        JsonNode widgets = node.get(WIDGETS_VALUES);
        if (isAllowedModelNode(type)) {
            if (type.contains("loraloader")) extractLoras(widgets, results);
            else extractModelFromList(widgets, results);
        }

        if (type.contains("power lora loader") && node.has(INPUTS)) {
            extractPowerLoras(node.get(INPUTS), results);
        }
    }

    private void applySampler(Sampler best, double fluxGuidance, Graph graph, Map<String, String> results) {
        JsonNode sampler = best.node();
        long maxSteps = best.steps();
        JsonNode widgets = sampler.get(WIDGETS_VALUES);

        results.put(ACTIVE_SAMPLER_ID, sampler.get("id").asText());
        if (maxSteps > -1) results.put(KEY_STEPS, String.valueOf(maxSteps));

        long seed = resolveNumericParam(sampler, "seed", graph);
        if (seed == -1) seed = resolveNumericParam(sampler, NOISE_SEED, graph);
        if (seed == -1) seed = extractSeedFromWidgets(widgets);
        if (seed > -1) results.put("Seed", String.valueOf(seed));

        double cfg = resolveFloatParam(sampler, "cfg", graph);
        if (cfg == -1 || Math.abs(cfg - maxSteps) < 0.001 || cfg < 1.0) {
            cfg = extractCfgFromWidgets(widgets, maxSteps);
        }
        putCfg(results, cfg, fluxGuidance);

        String name = resolveStringParam(sampler, SAMPLER, graph);
        if (name == null) name = extractKeyword(widgets, SAMPLER_KEYWORDS);

        String scheduler = resolveStringParam(sampler, SCHEDULER, graph);
        if (scheduler == null) scheduler = extractKeyword(widgets, SCHEDULER_KEYWORDS);

        putSamplerAndScheduler(results, name, scheduler);
        extractPromptsGraph(sampler, graph, results);
    }

    private void readPromptNodes(JsonNode nodes, Map<String, String> results) {
        for (JsonNode node : nodes) {
            if (isNodeActive(node) && isTextOrPrimitiveNode(node)) {
                extractPromptText(node, node.get(WIDGETS_VALUES), results, KEY_PROMPT);
            }
        }
    }

    private JsonNode traceBackToSampler(JsonNode node, Graph graph, Walk walk, int depth) {
        if (depth > MAX_DEPTH) return null;
        String type = getNodeType(node).toLowerCase();

        if (isSamplerType(type)) {
            return node;
        }

        if (node.has(INPUTS)) {
            for (JsonNode input : node.get(INPUTS)) {
                JsonNode found = traceThroughInput(input, type, graph, walk, depth);
                if (found != null) return found;
            }
        }
        return null;
    }

    private JsonNode traceThroughInput(JsonNode input, String type, Graph graph, Walk walk, int depth) {
        String name = input.get("name").asText().toLowerCase();
        boolean followsImage = name.contains("image") || name.contains("latent") || name.contains("pixels") || name.contains("samples") || name.contains("vae");
        boolean isReroute = type.contains("reroute") || type.contains("node") || type.contains("pipe");
        if (!followsImage && !isReroute) return null;

        JsonNode source = graph.source(input);
        if (source == null || !isNodeActive(source) || !walk.enter(source)) return null;
        JsonNode found = traceBackToSampler(source, graph, walk, depth + 1);
        walk.leave(source);
        return found;
    }

    private void extractPromptsGraph(JsonNode sampler, Graph graph, Map<String, String> results) {
        String pos = traceInputToText(sampler, "positive", graph, new Walk(sampler), 0);
        if (pos != null && !pos.isEmpty()) results.put(KEY_PROMPT, pos);

        String neg = traceInputToText(sampler, NEGATIVE, graph, new Walk(sampler), 0);
        if (neg != null && !neg.isEmpty()) results.put(KEY_NEGATIVE, neg);
    }

    private String traceInputToText(JsonNode node, String inputNameMatch, Graph graph, Walk walk, int depth) {
        if (depth > MAX_DEPTH || !node.has(INPUTS)) return null;

        for (JsonNode input : node.get(INPUTS)) {
            String name = input.get("name").asText().toLowerCase();
            JsonNode source = name.contains(inputNameMatch) ? graph.source(input) : null;
            if (source != null && isNodeActive(source)) {
                String type = getNodeType(source);
                // A prompt node ends the search, even if it holds no text.
                if (isPromptNode(type)) return resolveNodeText(source, graph, walk, 0);
                String text = relayedText(source, type, graph, walk, depth);
                if (text != null) return text;
            }
        }
        return null;
    }

    private boolean isPromptNode(String type) {
        return type.contains("cliptextencode") || type.contains(PROMPT);
    }

    private String relayedText(JsonNode source, String type, Graph graph, Walk walk, int depth) {
        if (!relaysText(type) || !walk.enter(source)) return null;
        String text = followRelay(source, graph, walk, depth);
        walk.leave(source);
        return text;
    }

    private boolean relaysText(String type) {
        return PASSTHROUGH_TYPES.stream().anyMatch(type::contains) || type.contains("combine") || type.contains("average")
                || type.contains("cond") || type.contains(CONCAT) || type.contains("jps") || type.contains("text");
    }

    private String followRelay(JsonNode relay, Graph graph, Walk walk, int depth) {
        for (String inputName : RELAY_INPUTS) {
            String text = traceInputToText(relay, inputName, graph, walk, depth + 1);
            if (text != null) return text;
        }
        String ownText = resolveNodeText(relay, graph, walk, 0);
        return ownText == null || ownText.isEmpty() ? null : ownText;
    }

    private String resolveNodeText(JsonNode node, Graph graph, Walk walk, int depth) {
        if (depth > MAX_DEPTH) return null;
        String type = getNodeType(node).toLowerCase();

        if (type.contains(CONCAT) || type.contains("jps")) return resolveStringSource(node, graph, walk, depth);

        if (node.has(INPUTS)) {
            for (JsonNode input : node.get(INPUTS)) {
                String resolved = textThroughInput(input, type, graph, walk, depth);
                if (resolved != null && !resolved.isEmpty()) {
                    return type.contains(STRING_REPLACE) ? replaceText(node, resolved) : resolved;
                }
            }
        }
        return longestWidgetPrompt(node);
    }

    /** A string replace node's widgets are the text, what to find and what to put in its place. */
    private String replaceText(JsonNode node, String text) {
        JsonNode widgets = node.get(WIDGETS_VALUES);
        if (widgets == null || widgets.size() < 3) return text;
        JsonNode find = widgets.get(1);
        JsonNode with = widgets.get(2);
        if (!find.isTextual() || !with.isTextual() || find.asText().isEmpty()) return text;
        return text.replace(find.asText(), with.asText());
    }

    private String textThroughInput(JsonNode input, String type, Graph graph, Walk walk, int depth) {
        String name = input.get("name").asText().toLowerCase();
        if (!carriesText(name, type)) return null;

        JsonNode source = graph.source(input);
        if (source == null || !isNodeActive(source) || !walk.enter(source)) return null;
        String resolved = resolveStringSource(source, graph, walk, depth + 1);
        walk.leave(source);
        return resolved;
    }

    private boolean carriesText(String inputName, String type) {
        if (inputName.startsWith("any_") && type.contains("switch")) return true;
        boolean isValidInput = inputName.contains("text") || inputName.contains(STRING) || inputName.contains(PROMPT) ||
                inputName.equals(VALUE) || inputName.equals("input") || inputName.equals("question");
        if (isValidInput) return true;
        boolean isAnyInput = inputName.isEmpty() || inputName.equals("*");
        return isAnyInput && PASSTHROUGH_TYPES.stream().anyMatch(type::contains);
    }

    private String longestWidgetPrompt(JsonNode node) {
        if (!node.has(WIDGETS_VALUES)) return null;
        String bestText = null;
        for (JsonNode w : node.get(WIDGETS_VALUES)) {
            if (w.isTextual()) {
                String val = w.asText().trim();
                if (isValidPrompt(val) && (bestText == null || val.length() > bestText.length())) {
                    bestText = val;
                }
            }
        }
        return bestText;
    }

    private String resolveStringSource(JsonNode node, Graph graph, Walk walk, int depth) {
        if (depth > MAX_DEPTH) return "";
        String type = getNodeType(node).toLowerCase();

        if (type.contains(CONCAT) || type.contains("jps") || type.contains("combin")) {
            return joinText(node, graph, walk, depth);
        }

        return resolveNodeText(node, graph, walk, depth);
    }

    /** The text of the linked text inputs, ordered by input name, else of the node's widgets. */
    private String joinText(JsonNode node, Graph graph, Walk walk, int depth) {
        String type = getNodeType(node).toLowerCase();
        boolean dynamic = type.contains(DYNAMIC_CONCAT);
        String delimiter = type.contains("jps") ? delimiterOf(node) : ", ";

        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, JsonNode> entry : textInputsByName(node, dynamic).entrySet()) {
            if (dynamic && !isSwitchedOn(node, entry.getKey())) continue;
            String part = linkedText(entry.getValue(), graph, walk, depth);
            if (part != null && !part.isEmpty()) {
                if (!sb.isEmpty()) sb.append(delimiter);
                sb.append(part);
            }
        }

        if (sb.isEmpty() && node.has(WIDGETS_VALUES)) {
            appendWidgetPrompts(node.get(WIDGETS_VALUES), sb);
        }
        return sb.toString().trim();
    }

    /** The delimiter a JPS concatenate node is set to (its first widget); a comma if it names none. */
    private String delimiterOf(JsonNode node) {
        JsonNode widgets = node.get(WIDGETS_VALUES);
        String name = widgets != null && widgets.size() > 0 && widgets.get(0).isTextual() ? widgets.get(0).asText() : "";
        return switch (name) {
            case "newline" -> "\n";
            case "space" -> " ";
            default -> ", ";
        };
    }

    /**
     * A dynamic concatenate node has a switch for each text input after its delimiter: the widget
     * at the input's number. An input without a switch counts as on.
     */
    private boolean isSwitchedOn(JsonNode node, String inputName) {
        JsonNode widgets = node.get(WIDGETS_VALUES);
        int number = inputNumber(inputName);
        if (widgets == null || number < 1 || number >= widgets.size() || !widgets.get(number).isBoolean()) return true;
        return widgets.get(number).asBoolean();
    }

    private static int inputNumber(String inputName) {
        int underscore = inputName.lastIndexOf('_');
        if (underscore == -1) return -1;
        try {
            return Integer.parseInt(inputName.substring(underscore + 1));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private Map<String, JsonNode> textInputsByName(JsonNode node, boolean numeric) {
        Map<String, JsonNode> textInputs = numeric
                ? new TreeMap<>(Comparator.comparingInt(ComfyUIStrategy::inputNumber).thenComparing(Comparator.naturalOrder()))
                : new TreeMap<>();
        if (node.has(INPUTS)) {
            for (JsonNode input : node.get(INPUTS)) {
                String name = input.get("name").asText().toLowerCase();
                if (name.contains("text") || name.contains(STRING) || name.contains("input")) {
                    textInputs.put(input.get("name").asText(), input);
                }
            }
        }
        return textInputs;
    }

    private String linkedText(JsonNode input, Graph graph, Walk walk, int depth) {
        JsonNode linkedNode = graph.source(input);
        if (linkedNode == null || !walk.enter(linkedNode)) return null;
        String text = resolveStringSource(linkedNode, graph, walk, depth + 1);
        walk.leave(linkedNode);
        return text;
    }

    private void appendWidgetPrompts(JsonNode widgets, StringBuilder sb) {
        for (JsonNode w : widgets) {
            if (w.isTextual() && isValidPrompt(w.asText())) sb.append(w.asText()).append(" ");
        }
    }

    private void processGlobalSeedMap(JsonNode seedWidgets, JsonNode nodes, Map<String, String> results) {
        String activeSamplerId = results.get(ACTIVE_SAMPLER_ID);
        if (activeSamplerId == null) return;
        JsonNode widgetIndex = seedWidgets.get(activeSamplerId);
        if (widgetIndex != null) {
            for (JsonNode node : nodes) {
                if (String.valueOf(node.get("id").asInt()).equals(activeSamplerId)) {
                    putSeedFromWidget(node.get(WIDGETS_VALUES), widgetIndex.asInt(), results);
                }
            }
        }
        results.remove(ACTIVE_SAMPLER_ID);
    }

    private void putSeedFromWidget(JsonNode widgets, int index, Map<String, String> results) {
        if (widgets != null && widgets.size() > index) {
            JsonNode val = widgets.get(index);
            if (isNumeric(val)) results.put("Seed", val.asText());
        }
    }

    private void processInputsBlock(JsonNode inputs, JsonNode node, Map<String, String> results, boolean skipCoreParams) {
        String type = getNodeType(node).toLowerCase();
        String title = getNodeTitle(node).toLowerCase();
        boolean readCore = !skipCoreParams && !results.containsKey(LOCK_CORE_PARAMS);

        Iterator<Map.Entry<String, JsonNode>> fields = inputs.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            String k = field.getKey().toLowerCase();
            JsonNode v = field.getValue();

            if (readCore) putCoreParam(k, v, results);

            if (!isNumeric(v) && v.isTextual()) {
                String txt = v.asText();
                putModelAndLora(k, txt, type, inputs, results);
                putPrompt(k, txt, title, node, results);
            }
        }

        applyCustomNodes(inputs, node, type, title, results);
    }

    private void putCoreParam(String key, JsonNode value, Map<String, String> results) {
        if (key.equals(SCHEDULER)) results.put(KEY_SCHEDULER, value.asText());
        if (key.equals(SAMPLER_NAME)) results.put(KEY_SAMPLER, value.asText());

        if (isNumeric(value) || value.isTextual()) {
            String text = value.asText();
            if (key.equals(STEPS)) results.put(KEY_STEPS, text);
            if (key.equals("cfg") || key.equals("cfg_scale")) results.put("CFG", text);
            if ((key.equals("seed") || key.equals(NOISE_SEED)) && !results.containsKey("_seed_locked"))
                results.put("Seed", text);
        }
    }

    private void putModelAndLora(String key, String text, String type, JsonNode inputs, Map<String, String> results) {
        if (isAllowedModelNode(type) && isValidModelFile(text) && (key.contains("ckpt") || key.contains("model") || key.contains("unet") || key.contains("file"))) {
            results.put("Model", cleanFilename(text));
        }
        if (type.contains("lora") && key.contains("lora") && isValidModelFile(text)) {
            double strength = 1.0;
            if (inputs.has("strength_model")) strength = inputs.get("strength_model").asDouble();
            else if (inputs.has(STRENGTH)) strength = inputs.get(STRENGTH).asDouble();
            appendResult(results, KEY_LORAS, formatLoraString(cleanFilename(text), strength));
        }
    }

    private void putPrompt(String key, String text, String title, JsonNode node, Map<String, String> results) {
        if (isValidPrompt(text) && (key.contains(PROMPT) || key.contains("text"))) {
            appendResult(results, promptKey(title, node), text);
            extractLorasFromPrompt(text, results);
        }
    }

    private String promptKey(String title, JsonNode node) {
        return (title.contains(NEGATIVE) || isNegativeNode(node)) ? KEY_NEGATIVE : KEY_PROMPT;
    }

    /** Reads the node types the user has declared as their own prompt or LoRA stack nodes. */
    private void applyCustomNodes(JsonNode inputs, JsonNode node, String type, String title, Map<String, String> results) {
        if (userDataManager == null) return;
        List<String> customPromptNodes = userDataManager.getCustomPromptNodes();
        List<String> customLoraNodes = userDataManager.getCustomLoraNodes();

        if (customPromptNodes != null && customPromptNodes.stream().anyMatch(type::contains)
                && inputs.has(VALUE) && inputs.get(VALUE).isTextual()) {
            appendResult(results, promptKey(title, node), inputs.get(VALUE).asText());
        }

        if (customLoraNodes != null && customLoraNodes.stream().anyMatch(type::contains)
                && inputs.has(LORA_STACK) && inputs.get(LORA_STACK).isTextual()) {
            appendLoraStack(inputs.get(LORA_STACK).asText(), results);
        }
    }

    private void appendLoraStack(String stack, Map<String, String> results) {
        for (String lora : stack.split(",")) {
            String clean = lora.trim();
            if (!clean.isEmpty()) {
                appendResult(results, KEY_LORAS, formatLoraString(clean, 1.0));
            }
        }
    }

    private boolean isNodeActive(JsonNode node) {
        if (!node.has("mode")) return true;
        if (node.get("mode").isNumber()) {
            int m = node.get("mode").asInt();
            return m != 2 && m != 4;
        }
        return true;
    }

    private Map<Integer, Integer> buildLinkMap(JsonNode links) {
        Map<Integer, Integer> map = new HashMap<>();
        if (links != null)
            for (JsonNode link : links) if (link.size() >= 2) map.put(link.get(0).asInt(), link.get(1).asInt());
        return map;
    }

    private Map<Integer, JsonNode> buildNodeMap(JsonNode nodes) {
        Map<Integer, JsonNode> map = new HashMap<>();
        for (JsonNode node : nodes) map.put(node.get("id").asInt(), node);
        return map;
    }

    private boolean isNumeric(JsonNode node) {
        if (node == null || node.isBoolean()) return false;
        return node.isNumber() || (node.isTextual() && node.asText().matches("-?\\d+(\\.\\d+)?"));
    }

    private boolean isInteger(JsonNode node) {
        if (!isNumeric(node)) return false;
        String t = node.asText();
        return !t.contains(".") || t.endsWith(".0");
    }

    private long asLongSafe(JsonNode node) {
        try {
            return node.isNumber() ? node.asLong() : Long.parseLong(node.asText().split("\\.")[0]);
        } catch (Exception e) {
            return -1;
        }
    }

    private boolean isValidModelFile(String filename) {
        if (filename == null || filename.length() < 3) return false;
        String lower = filename.toLowerCase();
        if (VALID_EXTENSIONS.stream().noneMatch(lower::endsWith)) return false;
        if (IGNORED_FILENAME_PATTERNS.stream().anyMatch(lower::contains)) return false;
        return !lower.equals("true") && !lower.equals("false") && !lower.equals("none");
    }

    private String cleanFilename(String path) {
        if (path.contains("\\")) path = path.substring(path.lastIndexOf("\\") + 1);
        if (path.contains("/")) path = path.substring(path.lastIndexOf("/") + 1);
        return path.replaceAll("\\.(safetensors|gguf|ckpt|pt|pth|bin)$", "");
    }

    private boolean isValidPrompt(String text) {
        if (text == null || text.trim().isEmpty()) return false;
        if (isValidModelFile(text)) return false;
        if (text.startsWith("comma") || text.startsWith("newline")) return false;
        if (IGNORED_PROMPT_TEXTS.stream().anyMatch(text::equalsIgnoreCase)) return false;
        if (text.contains("Select Wildcard") && text.contains("Full Cache")) return false;
        return !text.equalsIgnoreCase("true") && !text.equalsIgnoreCase("false");
    }

    private String getNodeType(JsonNode node) {
        if (node.has(CLASS_TYPE)) return node.get(CLASS_TYPE).asText().toLowerCase();
        if (node.has("type")) return node.get("type").asText().toLowerCase();
        return "";
    }

    private String getNodeTitle(JsonNode node) {
        if (node.has(TITLE)) return node.get(TITLE).asText().toLowerCase();
        if (node.has(META) && node.get(META).has(TITLE))
            return node.get(META).get(TITLE).asText().toLowerCase();
        return "";
    }

    private boolean isTextOrPrimitiveNode(JsonNode node) {
        String type = getNodeType(node);
        if (type.contains("janus")) return false;
        return type.contains("text") || type.contains(PROMPT) || type.contains("primitive") || type.contains(STRING) ||
                type.contains("portrait") || type.contains("processor") || type.contains("wildcard") ||
                type.contains("manager");
    }

    private boolean isNegativeNode(JsonNode node) {
        String title = getNodeTitle(node).toLowerCase();
        if (title.contains(NEGATIVE)) return true;
        String type = getNodeType(node);
        return type.contains(NEGATIVE) || type.contains("neg ");
    }

    private void appendResult(Map<String, String> results, String key, String newText) {
        String existing = results.get(key);
        if (existing == null || existing.isEmpty()) results.put(key, newText);
        else if (!existing.contains(newText)) results.put(key, existing + ", " + newText);
    }

    private long resolveNumericParam(JsonNode node, String paramName, Graph graph) {
        if (!node.has(INPUTS)) return -1;
        for (JsonNode input : node.get(INPUTS)) {
            if (input.get("name").asText().toLowerCase().contains(paramName)) {
                JsonNode source = activeIntLinkedSource(input, graph);
                long linked = source == null ? -1 : extractFirstNumeric(source.get(WIDGETS_VALUES));
                if (linked > -1) return linked;

                JsonNode val = widgetValue(input);
                if (isNumeric(val)) return val.asLong();
            }
        }
        return -1;
    }

    /** As {@link Graph#source}, but only for a whole-number link id and an active node. */
    private JsonNode activeIntLinkedSource(JsonNode input, Graph graph) {
        if (!input.has("link") || !input.get("link").isInt()) return null;
        JsonNode source = graph.source(input);
        return source != null && isNodeActive(source) ? source : null;
    }

    private JsonNode widgetValue(JsonNode input) {
        return input.has(WIDGET) && input.get(WIDGET).has(VALUE) ? input.get(WIDGET).get(VALUE) : null;
    }

    private double resolveFloatParam(JsonNode node, String paramName, Graph graph) {
        if (node.has(INPUTS)) {
            for (JsonNode input : node.get(INPUTS)) {
                if (input.get("name").asText().toLowerCase().contains(paramName)) {
                    OptionalDouble value = floatFromInput(input, paramName, graph);
                    if (value.isPresent()) return value.getAsDouble();
                }
            }
        }
        return floatFromWidgets(node, paramName);
    }

    private OptionalDouble floatFromInput(JsonNode input, String paramName, Graph graph) {
        JsonNode source = activeIntLinkedSource(input, graph);
        if (source != null) {
            OptionalDouble linked = floatFromSource(source, paramName);
            if (linked.isPresent()) return linked;
        }
        JsonNode val = widgetValue(input);
        return isNumeric(val) ? OptionalDouble.of(val.asDouble()) : OptionalDouble.empty();
    }

    private OptionalDouble floatFromSource(JsonNode source, String paramName) {
        if (source.has(WIDGETS_VALUES)) {
            for (JsonNode w : source.get(WIDGETS_VALUES))
                if (isNumeric(w)) return OptionalDouble.of(w.asDouble());
        }
        if (source.has(INPUTS) && source.get(INPUTS).has(paramName)) {
            JsonNode v = source.get(INPUTS).get(paramName);
            if (isNumeric(v)) return OptionalDouble.of(v.asDouble());
        }
        return OptionalDouble.empty();
    }

    private double floatFromWidgets(JsonNode node, String paramName) {
        if (node.has(WIDGETS_VALUES)) {
            for (JsonNode w : node.get(WIDGETS_VALUES)) {
                if (isNumeric(w) && (paramName.equals(GUIDANCE) || isPlausibleCfg(paramName, w))) {
                    return w.asDouble();
                }
            }
        }
        return -1;
    }

    private boolean isPlausibleCfg(String paramName, JsonNode widget) {
        if (!paramName.contains("cfg") || widget.isIntegralNumber()) return false;
        double value = widget.asDouble();
        return value >= 1.0 && value <= 100.0;
    }

    private String resolveStringParam(JsonNode node, String paramName, Graph graph) {
        if (!node.has(INPUTS)) return null;
        for (JsonNode input : node.get(INPUTS)) {
            if (input.get("name").asText().toLowerCase().contains(paramName)) {
                JsonNode widget = widgetValue(input);
                if (widget != null) return widget.asText();

                JsonNode source = activeIntLinkedSource(input, graph);
                String linked = source == null ? null : stringFromSource(source);
                if (linked != null) return linked;
            }
        }
        return null;
    }

    private String stringFromSource(JsonNode source) {
        if (source.has(WIDGETS_VALUES)) {
            JsonNode w = source.get(WIDGETS_VALUES).get(0);
            if (w != null && w.isTextual()) return w.asText();
        }
        if (source.has(INPUTS)) {
            if (source.get(INPUTS).has(SAMPLER_NAME))
                return source.get(INPUTS).get(SAMPLER_NAME).asText();
            if (source.get(INPUTS).has(SCHEDULER))
                return source.get(INPUTS).get(SCHEDULER).asText();
        }
        return null;
    }

    private void extractModelFromList(JsonNode widgets, Map<String, String> results) {
        if (widgets == null) return;
        for (JsonNode w : widgets) {
            if (w.isTextual()) {
                String txt = w.asText();
                if (isValidModelFile(txt)) results.put("Model", cleanFilename(txt));
            }
        }
    }

    private long extractStepsFromWidgets(JsonNode widgets) {
        if (widgets == null) return -1;
        for (JsonNode w : widgets) {
            if (w.isBoolean()) continue;
            if (isInteger(w)) {
                long val = w.asLong();
                if (val > 1 && val <= 1000) return val;
            }
        }
        return -1;
    }

    private long extractSeedFromWidgets(JsonNode widgets) {
        if (widgets == null) return -1;
        for (JsonNode w : widgets)
            if (isNumeric(w)) {
                long val = w.asLong();
                if (val > 1000000) return val;
            }
        return -1;
    }

    private double extractCfgFromWidgets(JsonNode widgets, long stepsValue) {
        if (widgets == null) return -1;
        for (JsonNode w : widgets)
            if (isNumeric(w)) {
                double val = w.asDouble();
                if (stepsValue > 0 && Math.abs(val - stepsValue) < 0.001) continue;
                if (val >= 1.0 && val <= 100.0) return val;
            }
        return -1;
    }

    private String extractKeyword(JsonNode widgets, Set<String> keywords) {
        if (widgets == null) return null;
        for (JsonNode w : widgets)
            if (w.isTextual() && keywords.stream().anyMatch(w.asText().toLowerCase()::contains)) return w.asText();
        return null;
    }

    private void extractPromptText(JsonNode node, JsonNode widgets, Map<String, String> results, String targetKey) {
        if (widgets == null) return;
        if (node.has(INPUTS)) {
            for (JsonNode input : node.get(INPUTS)) {
                String name = input.get("name").asText().toLowerCase();
                if ((name.equals("text") || name.equals(STRING) || name.equals(PROMPT)) && input.has("link") && !input.get("link").isNull())
                    return;
            }
        }
        for (JsonNode w : widgets) {
            if (w.isTextual()) {
                String txt = w.asText().trim();
                if (isValidPrompt(txt)) {
                    appendResult(results, targetKey, txt);
                    extractLorasFromPrompt(txt, results);
                }
            }
        }
    }

    private String formatLoraString(String name, double strength) {
        return "<lora:" + name + ":" + formatDecimal(strength) + ">";
    }

    private void extractPowerLoras(JsonNode inputs, Map<String, String> results) {
        if (inputs == null) return;
        Iterator<Map.Entry<String, JsonNode>> fields = inputs.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            if (entry.getKey().startsWith("lora") && entry.getValue().isObject()) {
                appendPowerLora(entry.getValue(), results);
            }
        }
    }

    private void appendPowerLora(JsonNode lora, Map<String, String> results) {
        boolean isOn = lora.has("on") && lora.get("on").asBoolean(false);
        if (isOn && lora.has("lora")) {
            String name = lora.get("lora").asText();
            double strength = lora.has(STRENGTH) ? lora.get(STRENGTH).asDouble(1.0) : 1.0;
            if (isValidModelFile(name)) {
                appendResult(results, KEY_LORAS, formatLoraString(cleanFilename(name), strength));
            }
        }
    }

    private void extractLoras(JsonNode widgets, Map<String, String> results) {
        if (widgets == null) return;
        String name = null;
        double strength = 1.0;
        for (JsonNode w : widgets) {
            if (w.isTextual() && isValidModelFile(w.asText())) name = cleanFilename(w.asText());
            else if (isNumeric(w)) strength = w.asDouble();
        }
        if (name != null) {
            String existing = results.getOrDefault(KEY_LORAS, "");
            if (!existing.contains(name)) appendResult(results, KEY_LORAS, formatLoraString(name, strength));
        }
    }

    private void extractLorasFromPrompt(String promptText, Map<String, String> results) {
        if (promptText == null || !promptText.contains("<lora:")) return;
        // A tag ends in '>'. Searching past the last one would rescan the tail for every unclosed tag.
        Matcher m = LORA_TAG_PATTERN.matcher(promptText).region(0, promptText.lastIndexOf('>') + 1);
        while (m.find()) {
            String name = cleanFilename(m.group(1));
            String strVal = m.group(2);
            double strength = 1.0;
            if (strVal != null) {
                try {
                    strength = Double.parseDouble(strVal);
                } catch (NumberFormatException e) {
                    // Fallback to default strength 1.0 if not parseable
                }
            }
            String existing = results.getOrDefault(KEY_LORAS, "");
            if (!existing.contains(name)) appendResult(results, KEY_LORAS, formatLoraString(name, strength));
        }
    }

    private JsonNode getLinkedNodeApi(JsonNode node, String inputName, JsonNode root) {
        if (!node.has(INPUTS)) return null;
        JsonNode inputs = node.get(INPUTS);
        if (inputs.has(inputName)) {
            JsonNode val = inputs.get(inputName);
            if (val.isArray() && val.size() == 2) return root.get(val.get(0).asText());
        }
        return null;
    }

    private long resolveNumericParamRecursive(JsonNode node, String paramName, JsonNode root) {
        if (!node.has(INPUTS)) return -1;
        JsonNode inputs = node.get(INPUTS);
        if (inputs.has(paramName)) {
            JsonNode val = inputs.get(paramName);
            if (isNumeric(val)) return asLongSafe(val);
            if (val.isArray() && val.size() == 2) return resolveValueRecursive(root.get(val.get(0).asText()));
        }
        return -1;
    }

    private double resolveFloatParamRecursive(JsonNode node, String paramName, JsonNode root) {
        if (!node.has(INPUTS)) return -1;
        JsonNode inputs = node.get(INPUTS);
        if (inputs.has(paramName)) {
            JsonNode val = inputs.get(paramName);
            if (isNumeric(val)) return val.asDouble();
            if (val.isArray() && val.size() == 2)
                return resolveFloatValueRecursive(root.get(val.get(0).asText()));
        }
        return -1;
    }

    private String resolveStringParamRecursive(JsonNode node, String paramName, JsonNode root) {
        if (!node.has(INPUTS)) return null;
        JsonNode inputs = node.get(INPUTS);
        if (inputs.has(paramName)) {
            JsonNode val = inputs.get(paramName);
            if (val.isTextual()) return val.asText();
            if (val.isArray() && val.size() == 2) return stringValueOf(root.get(val.get(0).asText()));
        }
        return null;
    }

    private String stringValueOf(JsonNode source) {
        if (source == null || !source.has(INPUTS)) return null;
        JsonNode inputs = source.get(INPUTS);
        if (inputs.has(VALUE_CAPITALIZED)) return inputs.get(VALUE_CAPITALIZED).asText();
        if (inputs.has("text")) return inputs.get("text").asText();
        if (inputs.has(STRING)) return inputs.get(STRING).asText();
        return null;
    }

    private long resolveValueRecursive(JsonNode node) {
        if (node == null || !node.has(INPUTS)) return -1;
        JsonNode inputs = node.get(INPUTS);
        if (inputs.has(VALUE_CAPITALIZED)) return asLongSafe(inputs.get(VALUE_CAPITALIZED));
        if (inputs.has(VALUE)) return asLongSafe(inputs.get(VALUE));
        if (inputs.has("seed")) return asLongSafe(inputs.get("seed"));
        return -1;
    }

    private double resolveFloatValueRecursive(JsonNode node) {
        if (node == null || !node.has(INPUTS)) return -1;
        JsonNode inputs = node.get(INPUTS);
        if (inputs.has(VALUE_CAPITALIZED)) return inputs.get(VALUE_CAPITALIZED).asDouble();
        if (inputs.has(VALUE)) return inputs.get(VALUE).asDouble();
        return -1;
    }

    private boolean isAllowedModelNode(String type) {
        if (IGNORED_MODEL_NODE_TYPES.stream().anyMatch(type::contains)) return false;
        return ALLOWED_MODEL_NODE_TYPES.stream().anyMatch(type::contains);
    }

    private long extractFirstNumeric(JsonNode widgets) {
        if (widgets == null) return -1;
        for (JsonNode w : widgets) if (isNumeric(w)) return asLongSafe(w);
        return -1;
    }

    private String formatDecimal(double value) {
        return new DecimalFormat("#.##", new DecimalFormatSymbols(Locale.US)).format(value);
    }
}
