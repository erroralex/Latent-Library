-- File modified time in epoch milliseconds. NULL until known, then last_scanned is used.
ALTER TABLE images ADD COLUMN file_modified INTEGER;

-- Computed from file_path, so it needs no backfill and stays right after a rename or move.
ALTER TABLE images ADD COLUMN file_name TEXT GENERATED ALWAYS AS (
    substr(file_path, length(rtrim(file_path, replace(file_path, '/', ''))) + 1)
) VIRTUAL;

CREATE INDEX idx_images_sort_date
    ON images (COALESCE(file_modified, last_scanned, 0) DESC, file_path ASC);
CREATE INDEX idx_images_sort_name
    ON images (file_name COLLATE NOCASE, file_path);
