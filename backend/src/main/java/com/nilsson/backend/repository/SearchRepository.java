package com.nilsson.backend.repository;

import com.nilsson.backend.exception.ValidationException;
import com.nilsson.backend.model.ImageSort;
import com.nilsson.backend.service.FtsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Repository for executing complex, multi-criteria searches across the image library.
 * <p>
 * This class serves as the primary engine for the application's search functionality. It dynamically
 * constructs SQL queries that combine standard relational filtering (e.g., ratings, collection membership)
 * with high-performance full-text search (FTS) using SQLite's FTS5 extension.
 * <p>
 * Key Responsibilities:
 * <ul>
 *   <li><b>Dynamic Query Construction:</b> Builds complex SQL statements on-the-fly based on a combination
 *   of text queries, metadata filters (Model, Sampler, etc.), and collection constraints.</li>
 *   <li><b>FTS Integration:</b> Leverages the {@code metadata_fts} virtual table to perform rapid
 *   text-based lookups across all indexed image metadata and prompts.</li>
 *   <li><b>Filter Orchestration:</b> Manages the intersection of multiple filter types, ensuring that
 *   rating filters, collection boundaries, and search terms are applied correctly in a single atomic operation.</li>
 *   <li><b>Pagination Support:</b> Implements efficient {@code LIMIT} and {@code OFFSET} logic to support
 *   infinite scrolling and large result sets in the UI.</li>
 * </ul>
 */
@Repository
public class SearchRepository {

    private static final Logger log = LoggerFactory.getLogger(SearchRepository.class);
    private static final String FILTER_INCLUDE_AI_TAGS = "includeAiTags";
    private static final String FILTER_RATING = "Rating";
    private final JdbcClient jdbcClient;

    private static final Pattern NON_ALPHANUMERIC = Pattern.compile("[^a-zA-Z0-9]+");

    public SearchRepository(DataSource dataSource) {
        this.jdbcClient = JdbcClient.create(dataSource);
    }

    /**
     * Like {@link #findPaths} without a collection, but hides the images excluded from
     * {@code excludedFrom}. Smart collection previews match by filters, not by membership.
     */
    public List<String> findPreviewPaths(String query, Map<String, List<String>> filters, String excludedFrom, int limit) {
        return search(query, filters, null, excludedFrom, ImageSort.NEWEST, 0, limit);
    }

    public List<String> findPaths(String query, Map<String, List<String>> filters, String collectionName,
                                  ImageSort sort, int offset, int limit) {
        return search(query, filters, collectionName, collectionName, sort, offset, limit);
    }

    /** Ids of every matching image, unpaged, for filling a smart collection. */
    public List<Integer> findIds(String query, Map<String, List<String>> filters) {
        List<Object> params = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT i.id FROM images i ");
        appendCriteria(sql, params, query, filters, null, null);
        return jdbcClient.sql(sql.toString())
                .params(params)
                .query(Integer.class)
                .list();
    }

    /** How many images {@link #findPaths} would return without paging. */
    public long countPaths(String query, Map<String, List<String>> filters, String collectionName) {
        List<Object> params = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM images i ");
        appendCriteria(sql, params, query, filters, collectionName, collectionName);
        return jdbcClient.sql(sql.toString())
                .params(params)
                .query(Long.class)
                .single();
    }

    private List<String> search(String query, Map<String, List<String>> filters, String collectionName,
                                String excludedFrom, ImageSort sort, int offset, int limit) {
        if (offset < 0) throw new ValidationException("Offset cannot be negative.");
        if (limit <= 0) throw new ValidationException("Limit must be greater than zero.");

        List<Object> params = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT i.file_path FROM images i ");
        appendCriteria(sql, params, query, filters, collectionName, excludedFrom);
        sql.append(" ORDER BY ").append(sort.orderBy()).append(" LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);

        return jdbcClient.sql(sql.toString())
                .params(params)
                .query(String.class)
                .list();
    }

    /** Appends the joins and WHERE clause shared by all searches. */
    private void appendCriteria(StringBuilder sql, List<Object> params, String query,
                                Map<String, List<String>> filters, String collectionName, String excludedFrom) {
        if (collectionName != null && !collectionName.isBlank()) {
            sql.append("JOIN collection_images ci ON i.id = ci.image_id ");
            sql.append("JOIN collections c ON ci.collection_id = c.id ");
        }

        List<String> ftsClauses = ftsClauses(query, filters);

        sql.append("WHERE COALESCE(i.is_missing, 0) = 0 ");

        // A subquery rather than a join: FTS runs once, whichever index serves the ordering.
        if (!ftsClauses.isEmpty()) {
            sql.append(" AND i.id IN (SELECT image_id FROM metadata_fts WHERE metadata_fts MATCH ?) ");
            params.add(String.join(" AND ", ftsClauses));
        }

        if (collectionName != null && !collectionName.isBlank()) {
            sql.append(" AND c.name = ? ");
            params.add(collectionName);
        }

        if (filters != null && filters.containsKey(FILTER_RATING)) {
            List<String> ratingValues = chosenValues(filters.get(FILTER_RATING));
            if (!ratingValues.isEmpty()) {
                handleRatingFilter(sql, params, ratingValues);
            }
        }

        if (excludedFrom != null && !excludedFrom.isBlank()) {
            sql.append(" AND NOT EXISTS (SELECT 1 FROM collection_exclusions ce ")
                    .append("JOIN collections cx ON ce.collection_id = cx.id ")
                    .append("WHERE cx.name = ? AND ce.image_id = i.id) ");
            params.add(excludedFrom);
        }

    }

    /** The full-text conditions for the query and for every metadata filter. */
    private List<String> ftsClauses(String query, Map<String, List<String>> filters) {
        List<String> clauses = new ArrayList<>();
        if (query != null && !query.isBlank()) {
            clauses.add(textClause(query, filters));
        }
        if (filters != null) {
            for (Map.Entry<String, List<String>> entry : filters.entrySet()) {
                String key = entry.getKey();
                // Tags are a switch on the text search, and rating is a column of its own.
                if (!FILTER_INCLUDE_AI_TAGS.equals(key) && !FILTER_RATING.equals(key)) {
                    addFieldClause(clauses, key, entry.getValue());
                }
            }
        }
        return clauses;
    }

    private String textClause(String query, Map<String, List<String>> filters) {
        String generalQuery = Arrays.stream(query.trim().split("\\s+"))
                .map(s -> NON_ALPHANUMERIC.matcher(s).replaceAll(" ") + "*")
                .collect(Collectors.joining(" AND "));

        List<String> aiTags = filters == null ? null : filters.get(FILTER_INCLUDE_AI_TAGS);
        boolean includeAiTags = aiTags != null && !aiTags.isEmpty() && "true".equalsIgnoreCase(aiTags.get(0));

        return includeAiTags ? "(" + generalQuery + ")" : "global_text : (" + generalQuery + ")";
    }

    private void addFieldClause(List<String> clauses, String key, List<String> values) {
        if (values == null || values.isEmpty()) return;
        List<String> chosen = chosenValues(values);
        if (chosen.isEmpty()) return;

        String fieldQuery = chosen.stream()
                .map(v -> FtsService.formatFtsToken(key, v))
                .collect(Collectors.joining(" OR "));
        clauses.add("(" + fieldQuery + ")");
    }

    /** The values that restrict anything: "All" and blanks do not. */
    private static List<String> chosenValues(List<String> values) {
        return values.stream()
                .filter(v -> v != null && !v.isBlank() && !"All".equalsIgnoreCase(v))
                .toList();
    }

    private void handleRatingFilter(StringBuilder sql, List<Object> params, List<String> values) {
        List<String> conditions = new ArrayList<>();
        for (String val : values) {
            if ("Any Star Count".equalsIgnoreCase(val)) {
                conditions.add("i.rating > 0");
            } else {
                try {
                    Integer.parseInt(val);
                    conditions.add("i.rating = ?");
                    params.add(val);
                } catch (NumberFormatException e) {
                    log.warn("Invalid rating value skipped: {}", val);
                }
            }
        }
        if (!conditions.isEmpty()) {
            sql.append("AND (").append(String.join(" OR ", conditions)).append(") ");
        }
    }
}
