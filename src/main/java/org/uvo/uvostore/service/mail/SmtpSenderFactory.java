package org.uvo.uvostore.service.mail;

import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Component;
import org.uvo.uvostore.entity.mail.StoreMailSettings;
import org.uvo.uvostore.entity.mail.enums.SmtpSecurity;

import java.nio.charset.StandardCharsets;
import java.util.Properties;

/**
 * V49. Arma el cliente SMTP de una tienda con su configuración. Uno por envío: es barato, y así un cambio en el panel
 * vale desde el correo siguiente sin cachés que invalidar.
 */
@Component
public class SmtpSenderFactory {

    private final StoreMailPolicy policy;

    public SmtpSenderFactory(StoreMailPolicy policy) {
        this.policy = policy;
    }

    public JavaMailSender create(StoreMailSettings settings) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(settings.getSmtpHost());
        sender.setPort(settings.getSmtpPort());
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());
        boolean auth = settings.getSmtpUsername() != null && !settings.getSmtpUsername().isBlank();
        if (auth) {
            sender.setUsername(settings.getSmtpUsername());
            sender.setPassword(settings.getSmtpPassword());
        }
        Properties props = sender.getJavaMailProperties();
        props.put("mail.smtp.auth", String.valueOf(auth));
        // Sin estos tres, un servidor que acepta la conexión y no contesta deja el hilo del despachador colgado (R1).
        props.put("mail.smtp.connectiontimeout", String.valueOf(policy.connectTimeoutMs()));
        props.put("mail.smtp.timeout", String.valueOf(policy.readTimeoutMs()));
        props.put("mail.smtp.writetimeout", String.valueOf(policy.readTimeoutMs()));
        SmtpSecurity security = settings.getSmtpSecurity() == null ? SmtpSecurity.STARTTLS : settings.getSmtpSecurity();
        switch (security) {
            case STARTTLS -> {
                props.put("mail.smtp.starttls.enable", "true");
                // Exigido, no negociado: un servidor que no ofrece TLS no recibe la contraseña en claro.
                props.put("mail.smtp.starttls.required", "true");
                props.put("mail.smtp.ssl.checkserveridentity", "true");
            }
            case SSL -> {
                props.put("mail.smtp.ssl.enable", "true");
                props.put("mail.smtp.ssl.checkserveridentity", "true");
            }
            case NONE -> props.put("mail.smtp.starttls.enable", "false");
        }
        return sender;
    }
}
