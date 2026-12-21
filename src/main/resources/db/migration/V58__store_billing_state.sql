-- F3 del plan de sincronizacion con AlfozAPI (contrato v2 seccion 11): el derecho de uso de la tienda segun la
-- suscripcion de la empresa en AlfozAPI. Llega como un token firmado (Ed25519) por empuje a
-- PUT /api/platform/stores/{id}/entitlement y por consulta cada 15 minutos; StoreEntitlementService lo verifica y
-- es el unico que escribe estas columnas (Store las mapea solo para leer).
--
-- billing_state es independiente de status: status es la suspension manual del operador (PROD-23) y billing_state la
-- del cobro. El estado efectivo es el mas restrictivo de los dos, asi un pago no levanta una suspension puesta a mano,
-- ni al reves. NULL = la tienda nunca recibio un derecho (sin POS v2, o AlfozAPI sin firma): opera normal.
ALTER TABLE stores ADD COLUMN billing_state VARCHAR(12);
ALTER TABLE stores ADD COLUMN billing_seq BIGINT;
ALTER TABLE stores ADD COLUMN billing_since TIMESTAMPTZ;
ALTER TABLE stores ADD COLUMN billing_restrict_at TIMESTAMPTZ;
ALTER TABLE stores ADD COLUMN billing_suspend_at TIMESTAMPTZ;
ALTER TABLE stores ADD COLUMN billing_retention_until TIMESTAMPTZ;
ALTER TABLE stores ADD COLUMN billing_grace_until DATE;
-- Vencimiento del ultimo token aceptado: 72 h despues, sin uno nuevo, la tienda pasa a RESTRINGIDA (nunca a
-- SUSPENDIDA por una falla de la plataforma).
ALTER TABLE stores ADD COLUMN billing_token_expires_at TIMESTAMPTZ;
ALTER TABLE stores ADD COLUMN billing_checked_at TIMESTAMPTZ;

ALTER TABLE stores ADD CONSTRAINT stores_billing_state_valid
    CHECK (billing_state IS NULL OR billing_state IN ('ACTIVA', 'AVISO', 'RESTRINGIDA', 'SUSPENDIDA', 'BAJA'));

ALTER TABLE audit_events DROP CONSTRAINT audit_events_action_valid;
ALTER TABLE audit_events ADD CONSTRAINT audit_events_action_valid CHECK (action IN (
    'REFUND_REQUEST', 'REFUND_ISSUE', 'REFUND_RECORD_EXTERNAL', 'REFUND_RESOLVE',
    'ORDER_CANCEL', 'ORDER_PAYMENT_STATUS_UPDATE', 'ORDER_STOCK_SHORTAGE_RELEASE',
    'OUTBOX_RETRY', 'OUTBOX_RESOLVE',
    'PAYMENT_GATEWAY_UPDATE', 'BANK_TRANSFER_UPDATE', 'SETTINGS_MONEY_UPDATE', 'SETTINGS_STRIPE_UPDATE',
    'POS_CONNECTION_UPDATE', 'POS_KEY_REVOKE', 'POS_KEY_INSTALL',
    'SHIPPING_METHOD_CREDENTIALS_UPDATE',
    'MAIL_SETTINGS_UPDATE', 'MAIL_SUBSCRIPTION_UPDATE', 'MAIL_SENDER_DOMAIN_UPDATE', 'MAIL_PLAN_UPDATE',
    'USER_CREATE', 'USER_UPDATE', 'USER_ACTIVATE', 'USER_DEACTIVATE', 'USER_DELETE', 'USER_INVITATION_RESEND',
    'USER_INVITATION_ACCEPT', 'USER_PASSWORD_RESET', 'AUTH_LOGIN',
    'ROLE_CREATE', 'ROLE_UPDATE', 'ROLE_DELETE',
    'STORE_CREATE', 'STORE_DOMAIN_UPDATE', 'STORE_DOMAIN_VERIFY', 'STORE_STATUS_UPDATE', 'STORE_CLOSE',
    'STORE_OWNER_ACCESS_RECOVERY', 'STORE_BILLING_UPDATE',
    'COUPON_CREATE', 'COUPON_UPDATE', 'COUPON_DELETE', 'COUPON_STATUS_TOGGLE',
    'SHIPPING_RATE_CREATE', 'SHIPPING_RATE_UPDATE', 'SHIPPING_RATE_DELETE', 'SHIPPING_RATE_STATUS_TOGGLE',
    'SHIPPING_METHOD_CREATE', 'SHIPPING_METHOD_UPDATE', 'SHIPPING_METHOD_DELETE', 'SHIPPING_METHOD_STATUS_TOGGLE',
    'PRODUCT_PRICE_UPDATE', 'VARIATION_PRICE_UPDATE'));

-- REVISION MANUAL:
--   Derecho de uso de cada tienda, y cuando se verifico por ultima vez:
--     SELECT id, slug, status, billing_state, billing_seq, billing_since, billing_restrict_at, billing_suspend_at,
--            billing_token_expires_at, billing_checked_at FROM stores ORDER BY id;
--   Tiendas que llevan mas de 72 h sin un derecho vigente (estan RESTRINGIDA por la falla, no por el cobro):
--     SELECT id, slug, billing_state, billing_token_expires_at FROM stores
--      WHERE billing_token_expires_at < now() - interval '72 hours';
