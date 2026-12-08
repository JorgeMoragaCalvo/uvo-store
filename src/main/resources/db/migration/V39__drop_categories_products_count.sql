-- Cantidad de productos por categoria. categories.products_count era un contador desnormalizado que ningun
-- codigo actualizaba (ni el alta, edicion o borrado de productos, ni la sincronizacion con el POS): valia
-- siempre 0 y el panel mostraba 0 productos en todas las categorias. Ahora se cuenta al leer
-- (ProductRepository.countByCategory), asi que la columna sobra.
ALTER TABLE categories DROP COLUMN products_count;
