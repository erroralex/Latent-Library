package com.nilsson.backend.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;

/**
 * Repairs, at startup, data that earlier versions wrote wrongly. It changes rows only, never the
 * schema, and finds nothing to do on a database that is already sound.
 */
@Service
public class DataRepairService {

    private static final Logger log = LoggerFactory.getLogger(DataRepairService.class);

    private final JdbcClient jdbcClient;
    private final FtsService ftsService;

    public DataRepairService(DataSource dataSource, FtsService ftsService) {
        this.jdbcClient = JdbcClient.create(dataSource);
        this.ftsService = ftsService;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        Thread.ofVirtual().name("data-repair").start(() -> {
            try {
                repair();
            } catch (Exception e) {
                log.warn("Data repair stopped, will retry at next start", e);
            }
        });
    }

    public void repair() {
        // Earlier versions stored a tag again each time it was added.
        jdbcClient.sql("DELETE FROM image_tags WHERE rowid NOT IN "
                + "(SELECT MIN(rowid) FROM image_tags GROUP BY image_id, tag)").update();

        // Rows written without the image id as rowid piled up on every re-index.
        // Migration V2 recreated the table empty.
        boolean emptied = !exists("SELECT 1 FROM metadata_fts") && exists("SELECT 1 FROM images");
        if (emptied || exists("SELECT 1 FROM metadata_fts WHERE rowid IS NOT image_id")) {
            ftsService.rebuildFtsIndex();
        }
    }

    private boolean exists(String query) {
        return jdbcClient.sql("SELECT EXISTS (" + query + ")").query(Boolean.class).single();
    }
}
