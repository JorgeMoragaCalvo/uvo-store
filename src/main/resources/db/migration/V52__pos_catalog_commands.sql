-- F4 (S2, S3, S11; contrato v2 seccion 6): la tienda edita el catalogo del POS mediante comandos.
--
-- 1) Un comando por edicion del panel. Guarda lo que vio el administrador (base_version, base_values) y lo que pidio
-- (changes), para la fusion por campo si AlfozAPI responde VERSION_CONFLICT (plan 3.2). Cuelga del producto y se va
-- con el: la tienda la hereda el producto, igual que outbox_messages hereda la orden.
CREATE TABLE pos_catalog_commands (
    id           BIGSERIAL    PRIMARY KEY,
    product_id   BIGINT       NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    company_id   BIGINT       NOT NULL,
    external_id  BIGINT       NOT NULL,
    command_id   VARCHAR(64)  NOT NULL,
    kind         VARCHAR(30)  NOT NULL,
    base_version BIGINT,
    base_values  JSONB        NOT NULL,
    changes      JSONB        NOT NULL,
    status       VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    conflict     JSONB,
    error        TEXT,
    actor_email  VARCHAR(255),
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    resolved_at  TIMESTAMPTZ,
    CONSTRAINT uk_pos_catalog_commands_command UNIQUE (command_id),
    CONSTRAINT pos_catalog_commands_kind_valid CHECK (kind IN ('PRODUCT_EDIT')),
    CONSTRAINT pos_catalog_commands_status_valid
        CHECK (status IN ('PENDING', 'APPLIED', 'CONFLICT', 'REJECTED', 'SUPERSEDED', 'DISCARDED'))
);
CREATE INDEX idx_pos_catalog_commands_open ON pos_catalog_commands (product_id)
    WHERE status IN ('PENDING', 'CONFLICT', 'REJECTED');

-- 2) Su fila del outbox: ni orden ni usuario, siempre con empresa y con el cuerpo fijo.
ALTER TABLE outbox_messages DROP CONSTRAINT outbox_messages_type_valid;
ALTER TABLE outbox_messages ADD CONSTRAINT outbox_messages_type_valid
    CHECK (type IN ('POS_ORDER', 'ORDER_PLACED_EMAIL', 'ORDER_CONFIRMATION_EMAIL', 'CUSTOMER_INVITATION_EMAIL',
                    'ADMIN_INVITATION_EMAIL', 'PASSWORD_RESET_EMAIL', 'POS_DOCUMENT_PDF', 'POS_REVERSAL',
                    'POS_CREDIT_NOTE_PDF', 'SALE_DOCUMENT_EMAIL', 'POS_CATALOG_COMMAND'));
ALTER TABLE outbox_messages DROP CONSTRAINT outbox_messages_subject;
ALTER TABLE outbox_messages ADD CONSTRAINT outbox_messages_subject
    CHECK (CASE WHEN type IN ('ADMIN_INVITATION_EMAIL', 'PASSWORD_RESET_EMAIL')
                THEN order_id IS NULL AND user_id IS NOT NULL AND token_hash IS NOT NULL
                WHEN type = 'POS_CATALOG_COMMAND'
                THEN order_id IS NULL AND user_id IS NULL AND token_hash IS NULL AND company_id IS NOT NULL
                     AND payload IS NOT NULL
                ELSE order_id IS NOT NULL AND user_id IS NULL AND token_hash IS NULL END);

-- 3) S11: quien edita el catalogo y el stock del POS desde el panel. Se asignan al rol "Administrador" de cada
-- tienda (el del dueno, StoreOwnerRole); los roles propios los reciben cuando su tienda lo decida.
INSERT INTO permissions (name, guard_name, created_at, updated_at) VALUES
    ('pos_catalog.manage', 'web', now(), now()),
    ('pos_stock.manage', 'web', now(), now());
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.name IN ('pos_catalog.manage', 'pos_stock.manage')
WHERE r.name = 'Administrador';
