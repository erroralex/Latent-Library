package com.nilsson.backend.model;

/**
 * Sort orders for image listings. Only these fixed ORDER BY clauses reach the SQL. The path
 * tie-breaker keeps paging stable, and its direction lets one index serve both directions.
 */
public enum ImageSort {
    NEWEST("COALESCE(file_modified, last_scanned, 0) DESC, file_path ASC"),
    OLDEST("COALESCE(file_modified, last_scanned, 0) ASC, file_path DESC"),
    NAME_ASC("file_name COLLATE NOCASE ASC, file_path ASC"),
    NAME_DESC("file_name COLLATE NOCASE DESC, file_path DESC"),
    LARGEST("file_size DESC, file_path ASC"),
    SMALLEST("file_size ASC, file_path DESC");

    private final String orderBy;

    ImageSort(String orderBy) {
        this.orderBy = orderBy;
    }

    public String orderBy() {
        return orderBy;
    }
}
