package org.uvo.uvostore.entity.audit.enums;

/** PROD-18. Sobre qué recae el cambio; con {@code target_id} identifica la fila. */
public enum AuditTargetType {
    STORE,
    USER,
    ROLE,
    ORDER,
    PAYMENT_GATEWAY_CONFIG,
    POS_CONNECTION,
    SHIPPING_METHOD,
    SHIPPING_RATE,
    COUPON,
    PRODUCT,
    PRODUCT_VARIATION,
    /** Un plan del servicio de correo de la plataforma (V56); no es de ninguna tienda. */
    MAIL_PLAN,
    /** V65. La configuración del correo gratuito de la plataforma; tampoco es de una tienda. */
    MAIL_FREE_SERVICE
}
