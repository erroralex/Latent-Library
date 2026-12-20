package com.nilsson.backend.strategy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * Workflows can link nodes back to themselves. Following such links must end.
 */
class ComfyUILoopTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final ObjectNode workflow = mapper.createObjectNode();
    private final ArrayNode nodes = workflow.putArray("nodes");
    private final ArrayNode links = workflow.putArray("links");

    @Test
    @DisplayName("A join node linked to itself keeps its own text")
    void selfLinkedJoin() {
        sampler(2);
        encoder(2, 3);
        join(3, "fox", 3);

        assertEquals("fox", extract().get("Prompt"));
    }

    @Test
    @DisplayName("Two inputs that both loop")
    void twoLoopingInputs() {
        sampler(2);
        encoder(2, 3);
        join(3, "fox", 4, 4);
        join(4, "owl", 3, 3);

        assertEquals("owl, owl", extract().get("Prompt"));
    }

    @Test
    @DisplayName("A loop between the sampler and its conditioning")
    void loopingConditioning() {
        sampler(2);
        node(2, "ConditioningCombine", "conditioning_1", 2, "conditioning_2", 2);

        assertNull(extract().get("Prompt"));
    }

    @Test
    @DisplayName("A loop between the saved image and the sampler")
    void loopingImageInputs() {
        node(1, "SaveImage", "images", 2);
        node(2, "Reroute", "image_a", 2, "image_b", 2);

        assertNull(extract().get("Prompt"));
    }

    @Test
    @DisplayName("Joins that share their inputs are not followed once per path")
    void sharedInputs() {
        sampler(2);
        encoder(2, 3);
        for (int id = 3; id < 43; id++) {
            join(id, "", id + 1, id + 1);
        }
        text(43, "fox");

        extract();
    }

    @Test
    @DisplayName("A deep chain of joins without a loop is followed to its text")
    void deepJoin() {
        sampler(2);
        encoder(2, 3);
        for (int id = 3; id < 43; id++) {
            join(id, "", id + 1);
        }
        text(43, "fox");

        assertEquals("fox", extract().get("Prompt"));
    }

    @Test
    @DisplayName("A chain past the depth limit ends without overflowing the stack")
    void endlessJoin() {
        sampler(2);
        encoder(2, 3);
        for (int id = 3; id < 20_000; id++) {
            join(id, "", id + 1);
        }
        text(20_000, "fox");

        extract();
    }

    private Map<String, String> extract() {
        Map<String, String> results = new HashMap<>();
        assertTimeoutPreemptively(Duration.ofSeconds(5),
                () -> new ComfyUIStrategy().extract("nodes", nodes, workflow, results));
        return results;
    }

    private void sampler(int positive) {
        node(1, "SaveImage", "images", 0);
        node(0, "KSampler", "positive", positive);
    }

    private void encoder(int id, int source) {
        node(id, "CLIPTextEncode", "text", source);
    }

    private void join(int id, String ownText, int... sources) {
        Object[] inputs = new Object[sources.length * 2];
        for (int i = 0; i < sources.length; i++) {
            inputs[i * 2] = "string_" + i;
            inputs[i * 2 + 1] = sources[i];
        }
        node(id, "StringConcatenate", inputs).putArray("widgets_values").add(ownText);
    }

    private void text(int id, String value) {
        node(id, "PrimitiveString").putArray("widgets_values").add(value);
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
