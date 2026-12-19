-- File size in bytes. NULL until known, which sorts as the smallest.
ALTER TABLE images ADD COLUMN file_size INTEGER;

CREATE INDEX idx_images_sort_size ON images (file_size DESC, file_path ASC);
