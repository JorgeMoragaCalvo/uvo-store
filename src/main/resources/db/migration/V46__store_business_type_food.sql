-- Rubro Alimentos (docs/plan-tienda-por-rubro.md, 5.3.1): agrega FOOD al CHECK de V43.
--
-- Como V43, no cambia lo que las tiendas ya tienen: solo permite elegir el rubro nuevo.
ALTER TABLE stores DROP CONSTRAINT stores_business_type_valid;

ALTER TABLE stores ADD CONSTRAINT stores_business_type_valid
    CHECK (business_type IN ('APPAREL', 'FOOTWEAR', 'COSMETICS', 'HARDWARE', 'FOOD', 'OTHER'));
