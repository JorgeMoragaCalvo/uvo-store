-- F4 (contrato v2 §6.5). Editar y dar de baja una categoría vinculada a UvoPOS desde el panel: un comando
-- PATCH categories/{id} con name y/o active. Como los demás, la tienda no escribe esos campos hasta que el POS confirma.
ALTER TABLE pos_catalog_commands DROP CONSTRAINT pos_catalog_commands_kind_valid;
ALTER TABLE pos_catalog_commands ADD CONSTRAINT pos_catalog_commands_kind_valid
    CHECK (kind IN ('PRODUCT_EDIT', 'PRODUCT_CREATE', 'STOCK_ADJUST', 'CATEGORY_CREATE', 'CATEGORY_EDIT'));
