package org.uvo.uvostore.entity.mail.enums;

/** V49. Por dónde salen los correos de una tienda a sus compradores. */
public enum StoreMailMode {
    /** Sin servicio: esos correos no se envían. Es el valor de partida de toda tienda. */
    NONE,
    /** El servidor SMTP de la tienda, con sus credenciales. */
    OWN_SMTP,
    /** El servicio de la plataforma, contratado por mes con un plan. */
    PLATFORM
}
