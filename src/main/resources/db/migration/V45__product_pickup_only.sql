-- Etapa 5 por rubro: un producto que no se despacha (docs/plan-tienda-por-rubro.md, 6.3).
--
-- Un carrito con un producto asi ofrece solo los metodos de retiro en tienda, para todo el pedido. Los productos que ya
-- existen quedan como estaban: se pueden despachar.
ALTER TABLE products ADD COLUMN pickup_only BOOLEAN NOT NULL DEFAULT FALSE;
