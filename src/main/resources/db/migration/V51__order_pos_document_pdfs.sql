-- S12, contrato v2 seccion 6.7: el PDF del documento de una venta web.
--
-- AlfozAPI no deja el documento en una URL publica: la tienda lo pide (GET .../orders/external/{clave}/document,
-- firmado con la llave tienda->POS) cuando recibe un sale.document EMITIDO o ANULADO, y lo guarda aqui. El PDF lleva
-- el nombre y el RUT del comprador, por eso vive en la base y no en el almacenamiento de imagenes (/uploads y el
-- bucket son de lectura publica). Lo sirve solo el panel.
--
-- Una fila por documento (order_pos_documents.id, que el upsert por version conserva). document_version es la
-- version del aviso que se descargo: el upsert solo reemplaza con una igual o mayor, asi una descarga atrasada no
-- pisa el PDF de un documento anulado despues.

CREATE TABLE order_pos_document_pdfs (
    document_id      BIGINT PRIMARY KEY REFERENCES order_pos_documents(id) ON DELETE CASCADE,
    document_version INTEGER NOT NULL,
    content          BYTEA NOT NULL,
    content_sha256   VARCHAR(64) NOT NULL,
    size_bytes       INTEGER NOT NULL,
    fetched_at       TIMESTAMPTZ NOT NULL,
    CONSTRAINT order_pos_document_pdfs_version CHECK (document_version >= 0),
    CONSTRAINT order_pos_document_pdfs_size CHECK (size_bytes > 0)
);

-- La descarga es una fila del outbox, en su propio canal: un POS que no entrega PDFs no retrasa las ventas.
ALTER TABLE outbox_messages DROP CONSTRAINT outbox_messages_type_valid;
ALTER TABLE outbox_messages ADD CONSTRAINT outbox_messages_type_valid
    CHECK (type IN ('POS_ORDER', 'ORDER_PLACED_EMAIL', 'ORDER_CONFIRMATION_EMAIL', 'CUSTOMER_INVITATION_EMAIL',
                    'ADMIN_INVITATION_EMAIL', 'PASSWORD_RESET_EMAIL', 'POS_DOCUMENT_PDF'));
ALTER TABLE outbox_messages ADD CONSTRAINT outbox_messages_document_company
    CHECK (type <> 'POS_DOCUMENT_PDF' OR company_id IS NOT NULL);

-- REVISION MANUAL:
--
--   Descargas de PDF pendientes o fallidas:
--     SELECT m.id, m.store_id, o.order_number, m.company_id, m.status, m.attempts, m.last_error, m.created_at
--     FROM outbox_messages m JOIN orders o ON o.id = m.order_id
--     WHERE m.type = 'POS_DOCUMENT_PDF' AND m.status <> 'SENT' ORDER BY m.id DESC;
