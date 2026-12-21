-- Contrato v2, seccion 8.3 (plan de sincronizacion con AlfozAPI, S12). El documento que el POS emite por una venta
-- web: la boleta interna 999, o la boleta electronica 39 o la exenta 41. AlfozAPI lo avisa con sale.document
-- (POST /api/webhooks/pos/sale-document) al nacer, al emitirse, al fallar y al anularse.
--
-- Una fila por orden y empresa: una orden con productos de dos empresas va al POS como dos ventas, cada una con su
-- documento. La tienda la hereda de la orden (sin store_id, como order_refunds), y se borra con ella.
--
-- document_version es la del aviso: AlfozAPI la hace crecer por venta, y uno igual o menor que el guardado se
-- descarta (respuesta 200 con ignored = true). doc_type es NULL mientras el DTE esta PENDIENTE; entonces
-- expected_type dice si sera 39 o 41. sii_status es el texto de AlfozAPI (NO_APLICA, ACEPTADO...), sin CHECK: la
-- lista es suya. error_message es el motivo de un ERROR, solo para el panel: el seguimiento publico no lo muestra.
CREATE TABLE order_pos_documents (
    id               BIGSERIAL PRIMARY KEY,
    order_id         BIGINT       NOT NULL REFERENCES orders (id) ON DELETE CASCADE,
    company_id       BIGINT       NOT NULL,
    sale_id          BIGINT,
    document_version INTEGER      NOT NULL,
    doc_type         SMALLINT,
    expected_type    SMALLINT,
    folio            BIGINT,
    status           VARCHAR(20)  NOT NULL,
    sii_status       VARCHAR(40),
    issued_at        TIMESTAMPTZ,
    error_message    TEXT,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT order_pos_documents_order_company UNIQUE (order_id, company_id),
    CONSTRAINT order_pos_documents_status_valid CHECK (status IN ('PENDIENTE', 'EMITIDO', 'ERROR', 'ANULADO')),
    CONSTRAINT order_pos_documents_doc_type_valid CHECK (doc_type IS NULL OR doc_type IN (999, 39, 41)),
    CONSTRAINT order_pos_documents_expected_type_valid CHECK (expected_type IS NULL OR expected_type IN (39, 41)),
    CONSTRAINT order_pos_documents_version_valid CHECK (document_version >= 0),
    CONSTRAINT order_pos_documents_issued_has_folio
        CHECK (status NOT IN ('EMITIDO', 'ANULADO') OR (doc_type IS NOT NULL AND folio IS NOT NULL))
);

-- REVISION MANUAL: documentos con error de emision, para seguirlos con la empresa.
--   SELECT o.store_id, o.order_number, d.company_id, d.sale_id, d.error_message, d.updated_at
--     FROM order_pos_documents d JOIN orders o ON o.id = d.order_id
--    WHERE d.status = 'ERROR' ORDER BY d.updated_at DESC;
