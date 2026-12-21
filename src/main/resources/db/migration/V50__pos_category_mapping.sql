-- Contrato v2 seccion 5.2 (S5 del plan de sincronizacion): el vinculo entre una categoria del POS (AlfozAPI) y su
-- categoria en la tienda. Una categoria nueva del POS crea su par en la raiz del arbol; despues el aviso
-- category.state le cambia el nombre y la muestra u oculta, en orden de version.
--
-- Sin store_id: la tienda es la de la categoria (se borra con ella) y la empresa es la de la conexion.
CREATE TABLE pos_category_mapping (
    id               BIGSERIAL PRIMARY KEY,
    company_id       BIGINT      NOT NULL,
    external_id      BIGINT      NOT NULL,
    category_id      BIGINT      NOT NULL REFERENCES categories (id) ON DELETE CASCADE,
    catalog_version  BIGINT,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT pos_category_mapping_external_key UNIQUE (company_id, external_id),
    CONSTRAINT pos_category_mapping_category_key UNIQUE (category_id)
);
