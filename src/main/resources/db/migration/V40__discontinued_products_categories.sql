-- Productos y categorias descontinuados (eliminacion logica).
--
-- Un producto que aparece en una orden o que esta vinculado al POS no se puede borrar: order_items lo
-- referencia con ON DELETE RESTRICT, y borrar el vinculo haria que la siguiente carga del POS lo volviera a
-- crear. Al eliminarlo desde el panel se descontinua: queda la fila, con su historial, y deja de verse en la
-- tienda y en la lista del panel. Una categoria a la que solo le quedan productos o subcategorias
-- descontinuados se descontinua igual, para que el reporte de ventas por categoria conserve su nombre.
--
-- Descontinuado implica inactivo: la tienda solo filtra por active, y el CHECK impide que una ruta lo active
-- sin restaurarlo antes.
ALTER TABLE products ADD COLUMN discontinued_at TIMESTAMPTZ;
ALTER TABLE products ADD CONSTRAINT products_discontinued_inactive
    CHECK (discontinued_at IS NULL OR active = false);

ALTER TABLE categories ADD COLUMN discontinued_at TIMESTAMPTZ;
ALTER TABLE categories ADD CONSTRAINT categories_discontinued_inactive
    CHECK (discontinued_at IS NULL OR active = false);
