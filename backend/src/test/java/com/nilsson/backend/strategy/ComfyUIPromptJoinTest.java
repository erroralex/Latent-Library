package com.nilsson.backend.strategy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * How a positive prompt is put together from the text nodes that feed it: the switches of a
 * dynamic concatenate node, its delimiter, switch nodes that pick one of their inputs, and
 * string replacements. The last test is the shape of a real workflow, with neutral text.
 */
class ComfyUIPromptJoinTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final ObjectNode workflow = mapper.createObjectNode();
    private final ArrayNode nodes = workflow.putArray("nodes");
    private final ArrayNode links = workflow.putArray("links");

    @Test
    @DisplayName("A dynamic concatenate node leaves out the inputs that are switched off")
    void switchedOffInputsAreSkipped() {
        sampler(2);
        encoder(2, 3);
        dynamicConcat(3, "comma", new boolean[]{true, false, true}, 4, 5, 6);
        text(4, "one");
        text(5, "two");
        text(6, "three");

        assertEquals("one, three", extract().get("Prompt"));
    }

    @Test
    @DisplayName("A dynamic concatenate node joins with the delimiter it is set to")
    void delimiterIsKept() {
        sampler(2);
        encoder(2, 3);
        dynamicConcat(3, "newline", new boolean[]{true, true}, 4, 5);
        text(4, "one");
        text(5, "two");

        assertEquals("one\ntwo", extract().get("Prompt"));
    }

    @Test
    @DisplayName("A dynamic concatenate node keeps its inputs in numeric order")
    void inputsAreInNumericOrder() {
        sampler(2);
        encoder(2, 3);
        boolean[] on = new boolean[10];
        java.util.Arrays.fill(on, true);
        ObjectNode join = node(3, "JPS_DynamicPromptConcatenate", "text_2", 4, "text_10", 5);
        join.putArray("widgets_values").add("comma").addAll(booleans(on));
        text(4, "second");
        text(5, "tenth");

        assertEquals("second, tenth", extract().get("Prompt"));
    }

    @Test
    @DisplayName("A switch node passes on its first input")
    void switchNodePicksFirstInput() {
        sampler(2);
        encoder(2, 3);
        node(3, "Any Switch (rgthree)", "any_01", 4, "any_02", 5);
        text(4, "first");
        text(5, "second");

        assertEquals("first", extract().get("Prompt"));
    }

    @Test
    @DisplayName("A string replace node substitutes its text")
    void stringReplaceIsApplied() {
        sampler(2);
        encoder(2, 3);
        node(3, "StringReplace", "string", 4).putArray("widgets_values").add("").add("{$colour}").add("red");
        text(4, "a {$colour} fox");

        assertEquals("a red fox", extract().get("Prompt"));
    }

    @Test
    @DisplayName("Prompts without any of these nodes are unchanged")
    void plainJoinIsUnchanged() {
        sampler(2);
        encoder(2, 3);
        node(3, "StringConcatenate", "string_a", 4, "string_b", 5);
        text(4, "one");
        text(5, "two");

        assertEquals("one, two", extract().get("Prompt"));
    }

    @Test
    @DisplayName("A styled prompt: scene text, a switched off note, and a style text with its placeholders replaced")
    void styledPrompt() {
        sampler(2);
        encoder(2, 20);
        // Main join: scene (on), bypassed helper (on, no text), note (off), styles (on).
        dynamicConcat(20, "comma", new boolean[]{true, true, true, false, true}, -1, 21, 22, 23, 24);
        node(21, "ImpactWildcardProcessor").putArray("widgets_values")
                .add("__wildcard__").add("(valley:1.3), (fog),         Cozy:").add("reproduce");
        node(22, "JanusImageUnderstanding").put("mode", 4).putArray("widgets_values").add("");
        node(23, "PromptManager").putArray("widgets_values").add("Sex").add("A woman, short hair");
        node(24, "Any Switch (rgthree)", "any_01", 25, "any_02", 26);
        // The first switch input: three replacements in a row after the joined styles.
        replace(25, 27, "{$extra}", "with extra detail");
        replace(27, 28, "{$tone}", "warm");
        replace(28, 29, "{$@}", "");
        node(29, "Text Concatenate (JPS)", "text1", 30).putArray("widgets_values").add("comma");
        dynamicConcat(30, "newline", new boolean[]{false, true, false, true}, 31, 32, 33, 34);
        text(31, "Unused style {$@}");
        text(32, "A {$tone} studio photo {$extra}, featuring: {$@}");
        text(33, "Unused style {$@}");
        text(34, "Second style {$tone}");
        replace(26, 34, "{$tone}", "cool");

        assertEquals("(valley:1.3), (fog),         Cozy:, "
                        + "A warm studio photo with extra detail, featuring: \nSecond style warm",
                extract().get("Prompt"));
    }

    private Map<String, String> extract() {
        Map<String, String> results = new HashMap<>();
        new ComfyUIStrategy().extract("nodes", nodes, workflow, results);
        return results;
    }

    private void sampler(int positive) {
        node(1, "SaveImage", "images", 0);
        node(0, "KSampler", "positive", positive);
    }

    private void encoder(int id, int source) {
        node(id, "CLIPTextEncode", "text", source);
    }

    private void text(int id, String value) {
        node(id, "PrimitiveString").putArray("widgets_values").add(value);
    }

    private void replace(int id, int source, String find, String with) {
        node(id, "StringReplace", "string", source).putArray("widgets_values").add("").add(find).add(with);
    }

    /**
     * A dynamic concatenate node: widgets are the delimiter and one switch per text input. The sources
     * are the node ids behind text_1, text_2 and so on; a negative id leaves that input unlinked.
     */
    private void dynamicConcat(int id, String delimiter, boolean[] on, int... sources) {
        ObjectNode join = node(id, "JPS_DynamicPromptConcatenate");
        ArrayNode inputs = (ArrayNode) join.get("inputs");
        for (int i = 0; i < sources.length; i++) {
            if (sources[i] < 0) continue;
            int link = links.size() + 1;
            inputs.addObject().put("name", "text_" + (i + 1)).put("link", link);
            links.addArray().add(link).add(sources[i]);
        }
        join.putArray("widgets_values").add(delimiter).addAll(booleans(on));
    }

    private ArrayNode booleans(boolean[] values) {
        ArrayNode array = mapper.createArrayNode();
        for (boolean value : values) array.add(value);
        return array;
    }

    /** Adds a node whose inputs are pairs of an input name and the id of the node it is linked to. */
    private ObjectNode node(int id, String type, Object... namesAndSources) {
        ObjectNode node = nodes.addObject().put("id", id).put("type", type);
        ArrayNode inputs = node.putArray("inputs");
        for (int i = 0; i < namesAndSources.length; i += 2) {
            int link = links.size() + 1;
            inputs.addObject().put("name", (String) namesAndSources[i]).put("link", link);
            links.addArray().add(link).add((int) namesAndSources[i + 1]);
        }
        return node;
    }
}
