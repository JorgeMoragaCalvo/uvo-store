package org.uvo.uvostore.entity.mail;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import org.uvo.uvostore.entity.mail.enums.SmtpSecurity;
import org.uvo.uvostore.entity.mail.enums.StoreMailMode;
import org.uvo.uvostore.entity.payment.EncryptedStringConverter;

import java.time.Instant;

/**
 * V49. El servicio de correo de una tienda: el suyo ({@code OWN_SMTP}), el de la plataforma ({@code PLATFORM}) o
 * ninguno. Sin fila es {@code NONE}. La clave es la tienda: una fila por tienda.
 *
 * <p>La contraseña del SMTP va cifrada como las credenciales de las pasarelas y nunca sale hacia el panel.
 */
@Entity
@Table(name = "store_mail_settings")
@Getter
@Setter
@NoArgsConstructor
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class StoreMailSettings {

    @Id
    @Column(name = "store_id")
    @EqualsAndHashCode.Include
    private Long storeId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private StoreMailMode mode = StoreMailMode.NONE;

    @Column(name = "smtp_host")
    private String smtpHost;

    @Column(name = "smtp_port")
    private Integer smtpPort;

    @Enumerated(EnumType.STRING)
    @Column(name = "smtp_security", length = 10)
    private SmtpSecurity smtpSecurity;

    @Column(name = "smtp_username")
    private String smtpUsername;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "smtp_password", columnDefinition = "text")
    private String smtpPassword;

    @Column(name = "from_email")
    private String fromEmail;

    @Column(name = "from_name", length = 120)
    private String fromName;

    @Column(name = "reply_to")
    private String replyTo;

    /** Si la tienda manda la boleta (con su PDF) al comprador cuando el POS la emite. */
    @Column(name = "send_sale_document", nullable = false)
    private boolean sendSaleDocument = true;

    /** Lo escribe el panel de dominios por la API de plataforma; solo cuenta en modo {@code PLATFORM}. */
    @Column(name = "sender_domain")
    private String senderDomain;

    @Column(name = "sender_domain_verified_at")
    private Instant senderDomainVerifiedAt;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private Instant updatedAt;

    public static StoreMailSettings empty(Long storeId) {
        StoreMailSettings settings = new StoreMailSettings();
        settings.setStoreId(storeId);
        return settings;
    }
}
