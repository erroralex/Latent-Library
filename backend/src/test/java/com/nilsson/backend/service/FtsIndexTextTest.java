package com.nilsson.backend.service;

import com.nilsson.backend.repository.ImageMetadataRepository;
import com.nilsson.backend.repository.TagRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Pins the text that is put into the search index, against a real FTS5 table. */
class FtsIndexTextTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("Metadata, tags and the user's own texts make up the indexed text")
    void indexedText() {
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + tempDir.resolve("fts.db"));
        JdbcClient jdbc = JdbcClient.create(dataSource);
        jdbc.sql("CREATE TABLE images(id INTEGER PRIMARY KEY, ai_tags TEXT, user_notes TEXT, "
                + "custom_prompt TEXT, custom_negative_prompt TEXT, custom_model TEXT)").update();
        jdbc.sql("CREATE VIRTUAL TABLE metadata_fts USING fts5(image_id UNINDEXED, global_text, ai_tags)").update();
        jdbc.sql("INSERT INTO images VALUES (1, 'cat, sofa', 'my note', NULL, 'no dogs', 'own-model')").update();

        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("Prompt", "a red fox");
        metadata.put("Negative", "blurry");
        metadata.put("Loras", "<lora:add-detail:0.8>, , plain, <LORA:x:y>");
        metadata.put("Model", "SDXL 1.0");
        metadata.put("Seed", null);
        ImageMetadataRepository metadataRepository = mock(ImageMetadataRepository.class);
        TagRepository tagRepository = mock(TagRepository.class);
        when(metadataRepository.getMetadata(1)).thenReturn(metadata);
        when(tagRepository.getTags(1)).thenReturn(Set.of("best of"));

        new FtsService(dataSource, metadataRepository, tagRepository).updateFtsIndex(1);

        assertEquals("a red fox blurry Loras_add_detail Loras_plain Loras_x_y Model_SDXL_1_0 tag_best_of "
                        + "my note  no dogs own-model",
                jdbc.sql("SELECT global_text FROM metadata_fts WHERE rowid = 1").query(String.class).single());
        assertEquals("cat, sofa",
                jdbc.sql("SELECT ai_tags FROM metadata_fts WHERE rowid = 1").query(String.class).single());
    }
}
