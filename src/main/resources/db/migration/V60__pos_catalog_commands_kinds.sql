-- F4 (S4, S6): los demas comandos de la tienda al POS. Crear un producto o una categoria (contrato v2 6.2 y 6.5) y
-- ajustar stock (seccion 7) van por la misma tabla y la misma fila del outbox que la edicion (V59).
--
-- Un comando de categoria cuelga de la categoria, no de un producto; y uno de creacion no tiene todavia Producto del
-- POS: external_id lo escribe la respuesta.
ALTER TABLE pos_catalog_commands ALTER COLUMN product_id DROP NOT NULL;
ALTER TABLE pos_catalog_commands ALTER COLUMN external_id DROP NOT NULL;
ALTER TABLE pos_catalog_commands ADD COLUMN category_id BIGINT REFERENCES categories (id) ON DELETE CASCADE;
ALTER TABLE pos_catalog_commands ADD CONSTRAINT pos_catalog_commands_subject
    CHECK ((product_id IS NULL) <> (category_id IS NULL));
ALTER TABLE pos_catalog_commands DROP CONSTRAINT pos_catalog_commands_kind_valid;
ALTER TABLE pos_catalog_commands ADD CONSTRAINT pos_catalog_commands_kind_valid
    CHECK (kind IN ('PRODUCT_EDIT', 'PRODUCT_CREATE', 'STOCK_ADJUST', 'CATEGORY_CREATE'));
CREATE INDEX idx_pos_catalog_commands_category_open ON pos_catalog_commands (category_id)
    WHERE status IN ('PENDING', 'CONFLICT', 'REJECTED');
