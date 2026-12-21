-- F4 (contrato v2 §6.4 y §6.3). Dos tipos de comando más y la variante a la que apunta uno:
--   * PRODUCT_DISCONTINUE / PRODUCT_REACTIVATE: «Eliminar» y «Restaurar» de un producto vinculado a UvoPOS se piden
--     también al POS (POST products/{id}/discontinue|reactivate), además de descontinuarlo o restaurarlo aquí.
--   * variation_id: la edición o el ajuste de stock de una variante vinculada. Cada variante es un Producto del POS
--     (contrato §4), así que external_id es el de la variante y product_id el del producto padre.
ALTER TABLE pos_catalog_commands DROP CONSTRAINT pos_catalog_commands_kind_valid;
ALTER TABLE pos_catalog_commands ADD CONSTRAINT pos_catalog_commands_kind_valid
    CHECK (kind IN ('PRODUCT_EDIT', 'PRODUCT_CREATE', 'STOCK_ADJUST', 'CATEGORY_CREATE', 'CATEGORY_EDIT',
                    'PRODUCT_DISCONTINUE', 'PRODUCT_REACTIVATE'));
ALTER TABLE pos_catalog_commands
    ADD COLUMN variation_id BIGINT REFERENCES product_variations (id) ON DELETE CASCADE;
ALTER TABLE pos_catalog_commands ADD CONSTRAINT pos_catalog_commands_variation_has_product
    CHECK (variation_id IS NULL OR product_id IS NOT NULL);
CREATE INDEX idx_pos_catalog_commands_variation ON pos_catalog_commands (variation_id) WHERE variation_id IS NOT NULL;
