-- Contrato v2, seccion 3.3 (plan de sincronizacion con AlfozAPI, A10 del lado tienda). AlfozAPI gobierna el ciclo
-- de vida de la conexion y se lo entrega a la tienda por la API de plataforma:
--   PUT  /api/platform/stores/{id}/pos-connection             estado, permisos y version de contrato, con seq
--   POST /api/platform/stores/{id}/pos-keys                   instala la llave nueva de una rotacion
--   POST /api/platform/stores/{id}/pos-keys/{key_id}/revoke   revoca una llave en el acto
--
-- link_state NULL = conexion creada sin estado de plataforma (contrato v1, o un alta sin "state"). state_seq es el
-- ultimo seq aplicado: uno igual o menor se ignora. scopes son los permisos de la llave tienda->POS, separados por
-- coma; los comprueba AlfozAPI, aqui solo se guardan para el panel.
ALTER TABLE pos_connections ADD COLUMN link_state VARCHAR(20);
ALTER TABLE pos_connections ADD COLUMN state_seq BIGINT NOT NULL DEFAULT 0;
ALTER TABLE pos_connections ADD COLUMN contract SMALLINT;
ALTER TABLE pos_connections ADD COLUMN scopes TEXT;
ALTER TABLE pos_connections ADD COLUMN state_changed_at TIMESTAMPTZ;
ALTER TABLE pos_connections ADD CONSTRAINT pos_connections_link_state_valid
    CHECK (link_state IS NULL OR link_state IN ('VINCULANDO', 'ACTIVA', 'PAUSADA', 'REVOCADA'));
ALTER TABLE pos_connections ADD CONSTRAINT pos_connections_contract_valid
    CHECK (contract IS NULL OR contract IN (1, 2));
ALTER TABLE pos_connections ADD CONSTRAINT pos_connections_state_seq_valid CHECK (state_seq >= 0);

-- La instalacion de una llave rotada queda en la auditoria (AuditCatalogConsistencyTest compara esta lista con
-- AuditAction).
ALTER TABLE audit_events DROP CONSTRAINT audit_events_action_valid;
ALTER TABLE audit_events ADD CONSTRAINT audit_events_action_valid CHECK (action IN (
    'REFUND_REQUEST', 'REFUND_ISSUE', 'REFUND_RECORD_EXTERNAL', 'REFUND_RESOLVE',
    'ORDER_CANCEL', 'ORDER_PAYMENT_STATUS_UPDATE', 'ORDER_STOCK_SHORTAGE_RELEASE',
    'OUTBOX_RETRY', 'OUTBOX_RESOLVE',
    'PAYMENT_GATEWAY_UPDATE', 'BANK_TRANSFER_UPDATE', 'SETTINGS_MONEY_UPDATE', 'SETTINGS_STRIPE_UPDATE',
    'POS_CONNECTION_UPDATE', 'POS_KEY_REVOKE', 'POS_KEY_INSTALL',
    'SHIPPING_METHOD_CREDENTIALS_UPDATE',
    'USER_CREATE', 'USER_UPDATE', 'USER_ACTIVATE', 'USER_DEACTIVATE', 'USER_DELETE', 'USER_INVITATION_RESEND',
    'USER_INVITATION_ACCEPT', 'USER_PASSWORD_RESET', 'AUTH_LOGIN',
    'ROLE_CREATE', 'ROLE_UPDATE', 'ROLE_DELETE',
    'STORE_CREATE', 'STORE_DOMAIN_UPDATE', 'STORE_DOMAIN_VERIFY', 'STORE_STATUS_UPDATE', 'STORE_CLOSE',
    'STORE_OWNER_ACCESS_RECOVERY',
    'COUPON_CREATE', 'COUPON_UPDATE', 'COUPON_DELETE', 'COUPON_STATUS_TOGGLE',
    'SHIPPING_RATE_CREATE', 'SHIPPING_RATE_UPDATE', 'SHIPPING_RATE_DELETE', 'SHIPPING_RATE_STATUS_TOGGLE',
    'SHIPPING_METHOD_CREATE', 'SHIPPING_METHOD_UPDATE', 'SHIPPING_METHOD_DELETE', 'SHIPPING_METHOD_STATUS_TOGGLE',
    'PRODUCT_PRICE_UPDATE', 'VARIATION_PRICE_UPDATE'));
