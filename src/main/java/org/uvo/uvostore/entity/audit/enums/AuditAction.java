package org.uvo.uvostore.entity.audit.enums;

/**
 * PROD-18. Lo que se audita. Cada constante nueva necesita su migración: {@code audit_events_action_valid} lista
 * los valores (B6), y {@code AuditCatalogConsistencyTest} falla si las dos listas se separan.
 */
public enum AuditAction {
    // Reembolsos: la intención (antes de llamar a la pasarela), el resultado, el registrado a mano y, desde GAP-02
    // (V31), la resolución de una intención cuyo resultado no se conocía.
    REFUND_REQUEST,
    REFUND_ISSUE,
    REFUND_RECORD_EXTERNAL,
    REFUND_RESOLVE,

    // Órdenes desde el panel. Desde GAP-03 (V32), también liberar a mano el bloqueo de una orden cobrada sin stock.
    ORDER_CANCEL,
    ORDER_PAYMENT_STATUS_UPDATE,
    ORDER_STOCK_SHORTAGE_RELEASE,

    // GAP-04 (V34). Una entrega del outbox que falló de forma definitiva, devuelta a la cola o cerrada a mano.
    OUTBOX_RETRY,
    OUTBOX_RESOLVE,

    // Dinero y credenciales.
    PAYMENT_GATEWAY_UPDATE,
    // IMP-07. Los datos de la transferencia bancaria de la tienda (target STORE).
    BANK_TRANSFER_UPDATE,
    SETTINGS_MONEY_UPDATE,
    SETTINGS_STRIPE_UPDATE,
    POS_CONNECTION_UPDATE,
    // IMP-08. Una llave de firma del POS revocada en el acto (target POS_CONNECTION).
    POS_KEY_REVOKE,
    // Contrato v2 §3.3. AlfozAPI instala la llave nueva de una rotación (target POS_CONNECTION).
    POS_KEY_INSTALL,
    SHIPPING_METHOD_CREDENTIALS_UPDATE,
    MAIL_SETTINGS_UPDATE,
    MAIL_SUBSCRIPTION_UPDATE,
    MAIL_SENDER_DOMAIN_UPDATE,
    MAIL_PLAN_UPDATE,
    /** V65. ROOT enciende, apaga o cambia el límite del correo gratuito de la plataforma. */
    MAIL_FREE_SERVICE_UPDATE,
    /** V65. ROOT saca a una tienda del correo gratuito, o la vuelve a incluir. */
    MAIL_FREE_EXCLUSION_UPDATE,

    // Administradores y su acceso.
    USER_CREATE,
    USER_UPDATE,
    USER_ACTIVATE,
    USER_DEACTIVATE,
    USER_DELETE,
    USER_INVITATION_RESEND,
    USER_INVITATION_ACCEPT,
    USER_PASSWORD_RESET,
    AUTH_LOGIN,

    ROLE_CREATE,
    ROLE_UPDATE,
    ROLE_DELETE,

    // Plataforma. Desde PROD-23 (V29) también suspender o reactivar, cerrar y recuperar el acceso del dueño.
    STORE_CREATE,
    STORE_DOMAIN_UPDATE,
    STORE_DOMAIN_VERIFY,
    STORE_STATUS_UPDATE,
    STORE_BILLING_UPDATE,
    STORE_CLOSE,
    STORE_OWNER_ACCESS_RECOVERY,

    // Lo que cambia cuánto se cobra.
    COUPON_CREATE,
    COUPON_UPDATE,
    COUPON_DELETE,
    COUPON_STATUS_TOGGLE,
    SHIPPING_RATE_CREATE,
    SHIPPING_RATE_UPDATE,
    SHIPPING_RATE_DELETE,
    SHIPPING_RATE_STATUS_TOGGLE,
    SHIPPING_METHOD_CREATE,
    SHIPPING_METHOD_UPDATE,
    SHIPPING_METHOD_DELETE,
    SHIPPING_METHOD_STATUS_TOGGLE,
    PRODUCT_PRICE_UPDATE,
    VARIATION_PRICE_UPDATE
}
