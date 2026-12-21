-- Etapa 3 por rubro: los filtros de la tienda (docs/plan-tienda-por-rubro.md, 5.2).
--
-- name_key y value_key son el nombre y el valor sin tildes y en minusculas: con ellas se filtra y se cuenta, para que
-- dos formas de escribir lo mismo sean una sola opcion. Las calcula SpecKeys al guardar; aqui se completan las filas
-- que ya existen con la misma regla. No se usa normalize(), que PostgreSQL solo admite en una base UTF-8.
--
-- value_key queda nula si el valor pasa de 100 caracteres: una lista de ingredientes no es una opcion de filtro.
ALTER TABLE product_specs ADD COLUMN name_key VARCHAR(60);
ALTER TABLE product_specs ADD COLUMN value_key VARCHAR(100);

UPDATE product_specs SET name_key = nullif(btrim(regexp_replace(
    lower(translate(name,
        'ÁÀÂÄÃÅáàâäãåÉÈÊËéèêëÍÌÎÏíìîïÓÒÔÖÕóòôöõÚÙÛÜúùûüÑñÇçÝýÿ',
        'AAAAAAaaaaaaEEEEeeeeIIIIiiiiOOOOOoooooUUUUuuuuNnCcYyy')),
    '[^a-z0-9]+', '-', 'g'), '-'), '');

UPDATE product_specs SET value_key = normalized.value_key
FROM (
    SELECT id, btrim(regexp_replace(
        lower(translate(value,
            'ÁÀÂÄÃÅáàâäãåÉÈÊËéèêëÍÌÎÏíìîïÓÒÔÖÕóòôöõÚÙÛÜúùûüÑñÇçÝýÿ',
            'AAAAAAaaaaaaEEEEeeeeIIIIiiiiOOOOOoooooUUUUuuuuNnCcYyy')),
        '\s+', ' ', 'g')) AS value_key
    FROM product_specs
) normalized
WHERE normalized.id = product_specs.id AND char_length(normalized.value_key) BETWEEN 1 AND 100;

CREATE INDEX product_specs_store_id_name_key_value_key_idx ON product_specs (store_id, name_key, value_key);

-- Las caracteristicas que el comerciante eligio como filtro, en el orden en que se muestran. Marca y atributos no
-- estan aqui: salen solos. name es como se lee en la tienda.
CREATE TABLE spec_filters (
    id BIGSERIAL PRIMARY KEY,
    store_id BIGINT NOT NULL REFERENCES stores(id),
    name VARCHAR(60) NOT NULL,
    name_key VARCHAR(60) NOT NULL,
    sort_order INTEGER NOT NULL,
    created_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ,
    CONSTRAINT spec_filters_store_id_name_key_key UNIQUE (store_id, name_key)
);

-- Para buscar las variantes que tienen un valor, y las variantes de un producto: ninguno de los dos caminos tenia indice.
CREATE INDEX product_variation_attributes_store_id_value_id_idx
    ON product_variation_attributes (store_id, attribute_value_id);
CREATE INDEX product_variations_product_id_idx ON product_variations (product_id);
