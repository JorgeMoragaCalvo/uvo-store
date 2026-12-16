-- Etapa 2 por rubro: la marca y las caracteristicas del producto (docs/plan-tienda-por-rubro.md, 5.1).
--
-- Son de la tienda, no del POS: el contrato no las envia y la carga del catalogo no las toca. Los productos que ya
-- existen quedan sin marca y sin caracteristicas hasta que el comerciante los edite.
CREATE TABLE brands (
    id BIGSERIAL PRIMARY KEY,
    store_id BIGINT NOT NULL REFERENCES stores(id),
    name VARCHAR(80) NOT NULL,
    slug VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ,
    CONSTRAINT brands_store_id_slug_key UNIQUE (store_id, slug)
);

-- Sin ON DELETE: una marca en uso no se borra. El panel lo avisa antes; esto lo impide por cualquier otra via.
ALTER TABLE products ADD COLUMN brand_id BIGINT REFERENCES brands(id);
CREATE INDEX products_store_id_brand_id_idx ON products (store_id, brand_id);

-- value admite textos largos (la lista de ingredientes de un cosmetico), y por eso ningun indice lo incluye:
-- PostgreSQL rechaza una entrada de indice de mas de 2704 bytes.
CREATE TABLE product_specs (
    id BIGSERIAL PRIMARY KEY,
    store_id BIGINT NOT NULL REFERENCES stores(id),
    product_id BIGINT NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    name VARCHAR(60) NOT NULL,
    value VARCHAR(2000) NOT NULL,
    sort_order INTEGER NOT NULL,
    created_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ
);
CREATE INDEX product_specs_product_id_sort_order_idx ON product_specs (product_id, sort_order);
CREATE INDEX product_specs_store_id_name_idx ON product_specs (store_id, name);
