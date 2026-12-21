-- Correo gratuito de la plataforma. ROOT lo enciende y apaga para todas las tiendas desde FrontPOS (AlfozAPI llama a
-- /api/platform/mail/free-service). Encendido, una tienda sin servicio propio (modo NONE, o sin fila en
-- store_mail_settings) envia a sus compradores por el SMTP de la plataforma, hasta un limite de correos al mes; al
-- llegar, sus correos de ese mes quedan fallidos (visibles en «Envios fallidos») y el mes siguiente vuelve a tener cupo.
-- ROOT puede ademas excluir una tienda del servicio gratuito hasta que la reincluya.

-- Una sola fila: la configuracion de toda la plataforma.
CREATE TABLE platform_mail_free_service (
    id             SMALLINT     PRIMARY KEY DEFAULT 1,
    enabled        BOOLEAN      NOT NULL DEFAULT FALSE,
    monthly_limit  INTEGER      NOT NULL DEFAULT 300,
    updated_at     TIMESTAMPTZ,
    updated_by     VARCHAR(64),
    CONSTRAINT platform_mail_free_service_single CHECK (id = 1),
    CONSTRAINT platform_mail_free_service_limit_positive CHECK (monthly_limit > 0)
);
INSERT INTO platform_mail_free_service (id) VALUES (1);

-- Las tiendas que ROOT saco del servicio gratuito. Sin fila: la tienda puede usarlo.
CREATE TABLE store_mail_free_exclusions (
    store_id     BIGINT       PRIMARY KEY REFERENCES stores(id) ON DELETE CASCADE,
    excluded_at  TIMESTAMPTZ  NOT NULL,
    excluded_by  VARCHAR(64),
    reason       VARCHAR(200)
);

-- Lo enviado por el servicio gratuito, aparte de lo de un plan contratado: cambiar de uno a otro a mitad de mes no le
-- quita cupo al plan.
ALTER TABLE store_mail_usage ADD COLUMN free_sent_count INTEGER NOT NULL DEFAULT 0;
ALTER TABLE store_mail_usage ADD CONSTRAINT store_mail_usage_free_not_negative CHECK (free_sent_count >= 0);

ALTER TABLE audit_events DROP CONSTRAINT audit_events_action_valid;
ALTER TABLE audit_events ADD CONSTRAINT audit_events_action_valid CHECK (action IN (
    'REFUND_REQUEST', 'REFUND_ISSUE', 'REFUND_RECORD_EXTERNAL', 'REFUND_RESOLVE',
    'ORDER_CANCEL', 'ORDER_PAYMENT_STATUS_UPDATE', 'ORDER_STOCK_SHORTAGE_RELEASE',
    'OUTBOX_RETRY', 'OUTBOX_RESOLVE',
    'PAYMENT_GATEWAY_UPDATE', 'BANK_TRANSFER_UPDATE', 'SETTINGS_MONEY_UPDATE', 'SETTINGS_STRIPE_UPDATE',
    'POS_CONNECTION_UPDATE', 'POS_KEY_REVOKE', 'POS_KEY_INSTALL',
    'SHIPPING_METHOD_CREDENTIALS_UPDATE',
    'MAIL_SETTINGS_UPDATE', 'MAIL_SUBSCRIPTION_UPDATE', 'MAIL_SENDER_DOMAIN_UPDATE', 'MAIL_PLAN_UPDATE',
    'MAIL_FREE_SERVICE_UPDATE', 'MAIL_FREE_EXCLUSION_UPDATE',
    'USER_CREATE', 'USER_UPDATE', 'USER_ACTIVATE', 'USER_DEACTIVATE', 'USER_DELETE', 'USER_INVITATION_RESEND',
    'USER_INVITATION_ACCEPT', 'USER_PASSWORD_RESET', 'AUTH_LOGIN',
    'ROLE_CREATE', 'ROLE_UPDATE', 'ROLE_DELETE',
    'STORE_CREATE', 'STORE_DOMAIN_UPDATE', 'STORE_DOMAIN_VERIFY', 'STORE_STATUS_UPDATE', 'STORE_CLOSE',
    'STORE_OWNER_ACCESS_RECOVERY', 'STORE_BILLING_UPDATE',
    'COUPON_CREATE', 'COUPON_UPDATE', 'COUPON_DELETE', 'COUPON_STATUS_TOGGLE',
    'SHIPPING_RATE_CREATE', 'SHIPPING_RATE_UPDATE', 'SHIPPING_RATE_DELETE', 'SHIPPING_RATE_STATUS_TOGGLE',
    'SHIPPING_METHOD_CREATE', 'SHIPPING_METHOD_UPDATE', 'SHIPPING_METHOD_DELETE', 'SHIPPING_METHOD_STATUS_TOGGLE',
    'PRODUCT_PRICE_UPDATE', 'VARIATION_PRICE_UPDATE'));

ALTER TABLE audit_events DROP CONSTRAINT audit_events_target_type_valid;
ALTER TABLE audit_events ADD CONSTRAINT audit_events_target_type_valid CHECK (target_type IN (
    'STORE', 'USER', 'ROLE', 'ORDER', 'PAYMENT_GATEWAY_CONFIG', 'POS_CONNECTION', 'SHIPPING_METHOD',
    'SHIPPING_RATE', 'COUPON', 'PRODUCT', 'PRODUCT_VARIATION', 'MAIL_PLAN', 'MAIL_FREE_SERVICE'));
