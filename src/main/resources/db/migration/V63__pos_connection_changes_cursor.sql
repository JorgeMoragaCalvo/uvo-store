-- S9 (contrato v2 §5.3). Hasta qué versión del POS leyó la tienda los cambios de productos y de categorías. La
-- conciliación pide products/changes y categories/changes desde aquí: así se recupera un product.state o un
-- category.state que se perdió, sin releer todo el catálogo. NULL = todavía no leyó: la primera pasada recorre todo
-- pero solo aplica a lo que ya está vinculado, para no crear de golpe cada producto publicado del POS.
ALTER TABLE pos_connections ADD COLUMN products_changes_after BIGINT;
ALTER TABLE pos_connections ADD COLUMN categories_changes_after BIGINT;
