-- S7, contrato v2 seccion 9: que parte de una venta se deshizo, por linea, y la reversa que se le manda al POS.
--
-- order_reversals: una fila por reembolso que devuelve productos o envio, y por cancelacion de una orden cobrada. seq
-- es el n de la clave de la reversa ante el POS ({orden}:{empresa}:R{n}), correlativo por orden. refund_id es el
-- reembolso que la origino (nulo en una cancelacion). Los montos son lo que se le devuelve al comprador, IVA incluido.
-- actor_email es el usuario del panel que la hizo: viaja al POS como actor (contrato 6.1).
--
-- order_reversal_lines: unidades y monto devueltos de cada linea de la orden. Lo que queda por devolver de una linea
-- es su cantidad (y su monto bruto) menos la suma de estas filas.
--
-- order_items.returned_quantity: unidades de la linea que ya pasaron por una reversa, hayan vuelto a bodega o no. La
-- restauracion de stock de una cancelacion o un reembolso total devuelve solo quantity - returned_quantity: las que
-- volvieron ya se sumaron, y las que no volvieron (restock false) no tienen que sumarse.
--
-- order_refunds: lo que pidio el panel, guardado con la intencion para crear la reversa cuando el reembolso se
-- confirma (tambien si se confirma despues, al resolver un PENDING). return_lines es [{order_item_id, quantity}];
-- nulo en un reembolso solo por monto.

ALTER TABLE order_items ADD COLUMN returned_quantity INTEGER NOT NULL DEFAULT 0;
ALTER TABLE order_items ADD CONSTRAINT order_items_returned_quantity_valid
    CHECK (returned_quantity >= 0 AND returned_quantity <= quantity);

ALTER TABLE order_refunds ADD COLUMN return_lines JSONB;
ALTER TABLE order_refunds ADD COLUMN return_shipping BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE order_refunds ADD COLUMN restock BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE order_reversals (
    id              BIGSERIAL PRIMARY KEY,
    order_id        BIGINT NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
    seq             INTEGER NOT NULL,
    refund_id       BIGINT REFERENCES order_refunds(id) ON DELETE SET NULL,
    reason          VARCHAR(20) NOT NULL,
    restock         BOOLEAN NOT NULL,
    shipping_amount NUMERIC(10,2) NOT NULL DEFAULT 0,
    total           NUMERIC(10,2) NOT NULL,
    actor_email     VARCHAR(255),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT order_reversals_order_seq UNIQUE (order_id, seq),
    CONSTRAINT order_reversals_seq_valid CHECK (seq BETWEEN 1 AND 99999),
    CONSTRAINT order_reversals_reason_valid CHECK (reason IN ('REEMBOLSO', 'CANCELACION')),
    CONSTRAINT order_reversals_amounts_valid CHECK (shipping_amount >= 0 AND total >= 0)
);

CREATE TABLE order_reversal_lines (
    id            BIGSERIAL PRIMARY KEY,
    reversal_id   BIGINT NOT NULL REFERENCES order_reversals(id) ON DELETE CASCADE,
    order_item_id BIGINT NOT NULL REFERENCES order_items(id) ON DELETE CASCADE,
    quantity      INTEGER NOT NULL,
    amount        NUMERIC(10,2) NOT NULL,
    CONSTRAINT order_reversal_lines_quantity_valid CHECK (quantity > 0),
    CONSTRAINT order_reversal_lines_amount_valid CHECK (amount >= 0)
);

CREATE INDEX order_reversal_lines_item ON order_reversal_lines (order_item_id);
CREATE INDEX order_reversal_lines_reversal ON order_reversal_lines (reversal_id);

ALTER TABLE outbox_messages DROP CONSTRAINT outbox_messages_type_valid;
ALTER TABLE outbox_messages ADD CONSTRAINT outbox_messages_type_valid
    CHECK (type IN ('POS_ORDER', 'ORDER_PLACED_EMAIL', 'ORDER_CONFIRMATION_EMAIL', 'CUSTOMER_INVITATION_EMAIL',
                    'ADMIN_INVITATION_EMAIL', 'PASSWORD_RESET_EMAIL', 'POS_DOCUMENT_PDF', 'POS_REVERSAL'));
ALTER TABLE outbox_messages ADD CONSTRAINT outbox_messages_reversal_company
    CHECK (type <> 'POS_REVERSAL' OR (company_id IS NOT NULL AND payload IS NOT NULL));
