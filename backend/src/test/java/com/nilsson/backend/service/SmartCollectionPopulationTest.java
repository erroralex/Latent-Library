package com.nilsson.backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nilsson.backend.model.CreateCollectionRequest;
import com.nilsson.backend.repository.CollectionRepository;
import com.nilsson.backend.repository.SearchRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Smart collection population against the real migrations.
 */
class SmartCollectionPopulationTest {

    @Test
    @DisplayName("A smart collection holds every match, beyond the former limit of 2,000")
    void populatesAllMatches(@TempDir Path tempDir) {
        DataSource dataSource = new DriverManagerDataSource("jdbc:sqlite:" + tempDir.resolve("smart.db"));
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        JdbcClient.create(dataSource)
                .sql("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 2101) "
                        + "INSERT INTO images(file_path, rating) SELECT '/lib/' || i || '.png', 5 FROM n")
                .update();
        CollectionRepository collections = new CollectionRepository(dataSource, new ObjectMapper());
        CollectionService service = new CollectionService(collections, new SearchRepository(dataSource));

        service.createCollection(new CreateCollectionRequest("Stars", true,
                new CreateCollectionRequest.CollectionFilters(null, null, null, "5", null)));

        assertEquals(2101, collections.getFilePaths("Stars").size());
    }
}
