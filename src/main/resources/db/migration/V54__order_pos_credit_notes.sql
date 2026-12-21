-- Contrato v2 seccion 9: las notas de credito (tipo 61) que el POS emite por las reversas de una venta web. Llegan en
-- el aviso sale.document de la venta, en credit_notes[], siempre la lista completa: cuando el aviso se aplica (version
-- mayor que la guardada) se reemplazan todas las de ese documento.
--
-- Una fila por documento de la venta (order_pos_documents) y reversa; reversal_key es la clave que la tienda le dio a
-- la reversa ({orden}:{empresa}:R{n}), y reversal_seq su n, para unirla con order_reversals.seq. Se borran con el
-- documento, y este con la orden. status: PENDIENTE (en la cola de emision), EMITIDO o ERROR; sii_status es el texto
-- de AlfozAPI, sin CHECK. error_message es el motivo de un ERROR, solo para el panel.
CREATE TABLE order_pos_credit_notes (
    id            BIGSERIAL PRIMARY KEY,
    document_id   BIGINT        NOT NULL REFERENCES order_pos_documents (id) ON DELETE CASCADE,
    reversal_key  VARCHAR(160)  NOT NULL,
    reversal_seq  INTEGER       NOT NULL,
    folio         BIGINT,
    status        VARCHAR(20)   NOT NULL,
    total         NUMERIC(12, 0) NOT NULL,
    sii_status    VARCHAR(40),
    issued_at     TIMESTAMPTZ,
    error_message TEXT,
    CONSTRAINT order_pos_credit_notes_key UNIQUE (document_id, reversal_key),
    CONSTRAINT order_pos_credit_notes_status_valid CHECK (status IN ('PENDIENTE', 'EMITIDO', 'ERROR')),
    CONSTRAINT order_pos_credit_notes_issued_has_folio CHECK (status <> 'EMITIDO' OR folio IS NOT NULL),
    CONSTRAINT order_pos_credit_notes_seq_valid CHECK (reversal_seq BETWEEN 1 AND 99999),
    CONSTRAINT order_pos_credit_notes_total_valid CHECK (total >= 0)
);

CREATE INDEX idx_order_pos_credit_notes_document ON order_pos_credit_notes (document_id);

-- REVISION MANUAL: notas de credito con error de emision.
--   SELECT o.store_id, o.order_number, d.company_id, n.reversal_key, n.error_message
--     FROM order_pos_credit_notes n JOIN order_pos_documents d ON d.id = n.document_id
--     JOIN orders o ON o.id = d.order_id
--    WHERE n.status = 'ERROR' ORDER BY o.id DESC;
