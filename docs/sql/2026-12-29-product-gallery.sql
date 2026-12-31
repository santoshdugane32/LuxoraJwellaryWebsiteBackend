-- Additional images are ordered per product. Existing primary images remain unchanged.
CREATE TABLE IF NOT EXISTS product_gallery_images (
    product_id bigint NOT NULL REFERENCES product(id) ON DELETE CASCADE,
    image_index integer NOT NULL,
    image_url varchar(1000),
    PRIMARY KEY (product_id, image_index)
);
