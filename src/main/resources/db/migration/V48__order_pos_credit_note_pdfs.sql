-- Contrato v2 seccion 9: el PDF de una nota de credito (tipo 61) de una reversa de la venta web.
--
-- Igual que el de la boleta (V44): la tienda lo pide a AlfozAPI
-- (GET .../orders/external/{venta}/reversal/{reversa}/document, firmado con la llave tienda->POS) cuando un aviso
-- sale.document trae la nota EMITIDO con folio, y lo guarda en la base porque lleva los datos del comprador.
--
-- La clave es (documento, numero de reversa) y no el id de order_pos_credit_notes: cada aviso reemplaza las filas de
-- las notas (V47), y el PDF no tiene por que bajarse otra vez. folio es el de la nota que se bajo: una nota emitida no
-- cambia de folio, pero si llegara otro se vuelve a pedir.

CREATE TABLE order_pos_credit_note_pdfs (
    document_id     BIGINT      NOT NULL REFERENCES order_pos_documents(id) ON DELETE CASCADE,
    reversal_seq    INTEGER     NOT NULL,
    folio           BIGINT      NOT NULL,
    content         BYTEA       NOT NULL,
    content_sha256  VARCHAR(64) NOT NULL,
    size_bytes      INTEGER     NOT NULL,
    fetched_at      TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (document_id, reversal_seq),
    CONSTRAINT order_pos_credit_note_pdfs_seq CHECK (reversal_seq BETWEEN 1 AND 99999),
    CONSTRAINT order_pos_credit_note_pdfs_size CHECK (size_bytes > 0)
);

ALTER TABLE outbox_messages DROP CONSTRAINT outbox_messages_type_valid;
ALTER TABLE outbox_messages ADD CONSTRAINT outbox_messages_type_valid
    CHECK (type IN ('POS_ORDER', 'ORDER_PLACED_EMAIL', 'ORDER_CONFIRMATION_EMAIL', 'CUSTOMER_INVITATION_EMAIL',
                    'ADMIN_INVITATION_EMAIL', 'PASSWORD_RESET_EMAIL', 'POS_DOCUMENT_PDF', 'POS_REVERSAL',
                    'POS_CREDIT_NOTE_PDF'));
ALTER TABLE outbox_messages ADD CONSTRAINT outbox_messages_credit_note_company
    CHECK (type <> 'POS_CREDIT_NOTE_PDF' OR company_id IS NOT NULL);

-- REVISION MANUAL:
--
--   Descargas de PDF de notas de credito pendientes o fallidas:
--     SELECT m.id, m.store_id, o.order_number, m.company_id, m.dedup_key, m.status, m.attempts, m.last_error
--     FROM outbox_messages m JOIN orders o ON o.id = m.order_id
--     WHERE m.type = 'POS_CREDIT_NOTE_PDF' AND m.status <> 'SENT' ORDER BY m.id DESC;
