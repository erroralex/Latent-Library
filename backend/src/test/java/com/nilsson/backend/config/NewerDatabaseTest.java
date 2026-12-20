package com.nilsson.backend.config;

import com.nilsson.backend.exception.ApplicationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A database migrated by a newer version has a schema these queries do not know.
 */
class NewerDatabaseTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("A database past the newest known migration is refused and not written to")
    void newerDatabaseIsRefused() throws IOException {
        Path file = tempDir.resolve("library.db");
        DataSource dataSource = new DriverManagerDataSource("jdbc:sqlite:" + file);
        DatabaseConfig config = new DatabaseConfig();
        config.flyway(dataSource).migrate();
        JdbcClient.create(dataSource).sql("""
                INSERT INTO flyway_schema_history (installed_rank, version, description, type, script,
                    checksum, installed_by, execution_time, success)
                VALUES (100, '100', 'From The Future', 'SQL', 'V100__From_The_Future.sql', 1, '', 0, 1)
                """).update();
        byte[] before = Files.readAllBytes(file);

        ApplicationException error = assertThrows(ApplicationException.class,
                () -> config.flyway(dataSource).migrate());

        assertTrue(error.getMessage().contains("DATABASE_TOO_NEW"), error.getMessage());
        assertArrayEquals(before, Files.readAllBytes(file));
    }
}
