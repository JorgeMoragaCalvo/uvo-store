-- Etapa 4 por rubro: el rubro de la tienda (docs/plan-tienda-por-rubro.md, 5.3).
--
-- Decide que atributos, caracteristicas, filtros y beneficios se sugieren (src/main/resources/rubros). No cambia lo que
-- la tienda ya tiene. Las que existen quedan en OTHER, que no sugiere nada: su rubro lo elige el comerciante en el panel.
--
-- Un rubro nuevo necesita su constante en BusinessType, su plantilla y una migracion que reemplace este CHECK.
ALTER TABLE stores ADD COLUMN business_type VARCHAR(30) NOT NULL DEFAULT 'OTHER';

ALTER TABLE stores ADD CONSTRAINT stores_business_type_valid
    CHECK (business_type IN ('APPAREL', 'FOOTWEAR', 'COSMETICS', 'HARDWARE', 'OTHER'));
