-- El correo de cada tienda (S12, contrato v2 punto abierto 5).
--
-- Hasta aqui todos los correos salian por el unico SMTP de la plataforma (spring.mail.*). Ahora los correos de la tienda
-- a sus compradores (pedido recibido, pago confirmado, invitacion y la boleta) salen por el servicio que elige cada
-- tienda:
--   NONE      sin servicio: esos correos no se envian (el valor de partida de toda tienda).
--   OWN_SMTP  el servidor SMTP de la tienda, con sus credenciales (la contrasena cifrada, como las de las pasarelas).
--   PLATFORM  el servicio de la plataforma, contratado por mes con un plan (mail_plans) que fija el precio y la cuota.
-- Los correos de acceso al panel (invitaciones, restablecer contrasena) siguen saliendo por el SMTP de la plataforma:
-- son de la plataforma, y el dueno de una tienda nueva los necesita antes de configurar nada.

-- Los planes del servicio de correo de la plataforma. Los define el operador (API de plataforma); ninguno viene sembrado
-- porque precio y cuota son una decision comercial. Un plan no se borra: se desactiva, y deja de ofrecerse.
CREATE TABLE mail_plans (
    id             BIGSERIAL    PRIMARY KEY,
    code           VARCHAR(40)  NOT NULL UNIQUE,
    name           VARCHAR(80)  NOT NULL,
    monthly_quota  INTEGER      NOT NULL,
    monthly_price  NUMERIC(12, 0) NOT NULL,
    active         BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT mail_plans_code_format CHECK (code ~ '^[a-z0-9][a-z0-9-]{1,39}$'),
    CONSTRAINT mail_plans_quota_positive CHECK (monthly_quota > 0),
    CONSTRAINT mail_plans_price_not_negative CHECK (monthly_price >= 0)
);

CREATE TABLE store_mail_settings (
    store_id                   BIGINT       PRIMARY KEY REFERENCES stores(id) ON DELETE CASCADE,
    mode                       VARCHAR(20)  NOT NULL DEFAULT 'NONE',
    smtp_host                  VARCHAR(255),
    smtp_port                  INTEGER,
    smtp_security              VARCHAR(10),
    smtp_username              VARCHAR(255),
    smtp_password              TEXT,
    from_email                 VARCHAR(255),
    from_name                  VARCHAR(120),
    reply_to                   VARCHAR(255),
    send_sale_document         BOOLEAN      NOT NULL DEFAULT TRUE,
    -- Lo escribe el panel de dominios (Cloudflare for SaaS) por la API de plataforma cuando el dominio de la tienda
    -- ya tiene SPF/DKIM del servicio de la plataforma. Solo se usa en modo PLATFORM.
    sender_domain              VARCHAR(255),
    sender_domain_verified_at  TIMESTAMPTZ,
    created_at                 TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at                 TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT store_mail_settings_mode_valid CHECK (mode IN ('NONE', 'OWN_SMTP', 'PLATFORM')),
    CONSTRAINT store_mail_settings_security_valid
        CHECK (smtp_security IS NULL OR smtp_security IN ('STARTTLS', 'SSL', 'NONE')),
    CONSTRAINT store_mail_settings_port_valid CHECK (smtp_port IS NULL OR smtp_port BETWEEN 1 AND 65535),
    CONSTRAINT store_mail_settings_own_smtp_complete CHECK (mode <> 'OWN_SMTP' OR (
        smtp_host IS NOT NULL AND smtp_port IS NOT NULL AND smtp_security IS NOT NULL AND from_email IS NOT NULL))
);

-- Una tienda tiene a lo mas una suscripcion ACTIVE (indice parcial). Cancelar la deja CANCELLED con ends_at al
-- comienzo del mes siguiente (hora de Chile): sigue vigente hasta entonces. Cambiar de plan cierra la anterior en el
-- acto. Precio y cuota se copian al contratar: cambiar el plan despues no cambia lo ya contratado.
CREATE TABLE store_mail_subscriptions (
    id             BIGSERIAL      PRIMARY KEY,
    store_id       BIGINT         NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    plan_id        BIGINT         NOT NULL REFERENCES mail_plans(id),
    plan_name      VARCHAR(80)    NOT NULL,
    monthly_quota  INTEGER        NOT NULL,
    monthly_price  NUMERIC(12, 0) NOT NULL,
    status         VARCHAR(20)    NOT NULL,
    started_at     TIMESTAMPTZ    NOT NULL,
    cancelled_at   TIMESTAMPTZ,
    ends_at        TIMESTAMPTZ,
    CONSTRAINT store_mail_subscriptions_status_valid CHECK (status IN ('ACTIVE', 'CANCELLED')),
    CONSTRAINT store_mail_subscriptions_cancel_complete
        CHECK (status = 'ACTIVE' OR (cancelled_at IS NOT NULL AND ends_at IS NOT NULL))
);
CREATE UNIQUE INDEX idx_store_mail_subscriptions_one_active
    ON store_mail_subscriptions (store_id) WHERE status = 'ACTIVE';
CREATE INDEX idx_store_mail_subscriptions_store ON store_mail_subscriptions (store_id, started_at);

-- Lo enviado por el servicio de la plataforma, por tienda y mes calendario de Chile (YYYY-MM). Se reserva con un UPDATE
-- condicionado a la cuota antes de enviar, y se devuelve si el envio falla.
CREATE TABLE store_mail_usage (
    store_id    BIGINT      NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    period      CHAR(7)     NOT NULL,
    sent_count  INTEGER     NOT NULL DEFAULT 0,
    PRIMARY KEY (store_id, period),
    CONSTRAINT store_mail_usage_period_format CHECK (period ~ '^[0-9]{4}-(0[1-9]|1[0-2])$'),
    CONSTRAINT store_mail_usage_not_negative CHECK (sent_count >= 0)
);

-- El correo de la boleta al comprador, con el PDF adjunto.
ALTER TABLE outbox_messages DROP CONSTRAINT outbox_messages_type_valid;
ALTER TABLE outbox_messages ADD CONSTRAINT outbox_messages_type_valid
    CHECK (type IN ('POS_ORDER', 'ORDER_PLACED_EMAIL', 'ORDER_CONFIRMATION_EMAIL', 'CUSTOMER_INVITATION_EMAIL',
                    'ADMIN_INVITATION_EMAIL', 'PASSWORD_RESET_EMAIL', 'POS_DOCUMENT_PDF', 'POS_REVERSAL',
                    'POS_CREDIT_NOTE_PDF', 'SALE_DOCUMENT_EMAIL'));
ALTER TABLE outbox_messages ADD CONSTRAINT outbox_messages_sale_document_email_company
    CHECK (type <> 'SALE_DOCUMENT_EMAIL' OR company_id IS NOT NULL);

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
    'STORE_OWNER_ACCESS_RECOVERY',
    'COUPON_CREATE', 'COUPON_UPDATE', 'COUPON_DELETE', 'COUPON_STATUS_TOGGLE',
    'SHIPPING_RATE_CREATE', 'SHIPPING_RATE_UPDATE', 'SHIPPING_RATE_DELETE', 'SHIPPING_RATE_STATUS_TOGGLE',
    'SHIPPING_METHOD_CREATE', 'SHIPPING_METHOD_UPDATE', 'SHIPPING_METHOD_DELETE', 'SHIPPING_METHOD_STATUS_TOGGLE',
    'PRODUCT_PRICE_UPDATE', 'VARIATION_PRICE_UPDATE'));

ALTER TABLE audit_events DROP CONSTRAINT audit_events_target_type_valid;
ALTER TABLE audit_events ADD CONSTRAINT audit_events_target_type_valid CHECK (target_type IN (
    'STORE', 'USER', 'ROLE', 'ORDER', 'PAYMENT_GATEWAY_CONFIG', 'POS_CONNECTION', 'SHIPPING_METHOD',
    'SHIPPING_RATE', 'COUPON', 'PRODUCT', 'PRODUCT_VARIATION', 'MAIL_PLAN'));

-- REVISION MANUAL:
--
--   Tiendas que venden pero no envian correos a sus compradores:
--     SELECT s.id, s.slug, coalesce(m.mode, 'NONE') AS mode FROM stores s
--     LEFT JOIN store_mail_settings m ON m.store_id = s.id
--     WHERE s.status = 'ACTIVE' AND coalesce(m.mode, 'NONE') = 'NONE';
--
--   Consumo del servicio de la plataforma en un mes, para cobrar:
--     SELECT u.store_id, u.period, u.sent_count, sub.plan_name, sub.monthly_quota, sub.monthly_price
--     FROM store_mail_usage u
--     LEFT JOIN store_mail_subscriptions sub ON sub.store_id = u.store_id AND sub.status = 'ACTIVE'
--     WHERE u.period = '2026-12' ORDER BY u.store_id;
