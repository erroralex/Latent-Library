-- Per image metadata lookups (one per row of every search and folder page) scanned the
-- whole table without this. Serves WHERE image_id = ? and WHERE image_id = ? AND key = ?.
CREATE INDEX IF NOT EXISTS idx_image_metadata_image_key ON image_metadata (image_id, key);
