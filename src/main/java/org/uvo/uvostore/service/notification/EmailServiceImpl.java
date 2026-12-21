package org.uvo.uvostore.service.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.uvo.uvostore.config.RecoveryModePolicy;

// The platform's SMTP relay (spring.mail.* in application.properties). Since V49 only the panel's access
// e-mails come through here; a store's e-mails to its buyers go through StoreMailer, with the store's own SMTP
// or the platform service. Same graceful-degradation pattern as every other external
// integration in this project (Chilexpress/Webpay/MercadoPago): if it isn't configured, log and
// skip instead of throwing, so a caller like checkout or password reset never breaks because mail
// isn't set up.
//
// PROD-13b: deliver() is the honest version, for the outbox — it reports what happened instead of
// swallowing it. send() is deliver() with the failure swallowed, for the synchronous callers.
@Service
public class EmailServiceImpl implements EmailService {

    private static final Logger log = LoggerFactory.getLogger(EmailServiceImpl.class);

    private final JavaMailSender mailSender;
    private final String mailHost;
    private final String fromAddress;
    private final RecoveryModePolicy recoveryMode;

    public EmailServiceImpl(JavaMailSender mailSender, String mailHost, String fromAddress) {
        this(mailSender, mailHost, fromAddress, RecoveryModePolicy.inactive());
    }

    @Autowired
    public EmailServiceImpl(JavaMailSender mailSender,
                             @Value("${spring.mail.host:}") String mailHost,
                             @Value("${app.mail.from:no-reply@uvostore.cl}") String fromAddress,
                             RecoveryModePolicy recoveryMode) {
        this.mailSender = mailSender;
        this.mailHost = mailHost;
        this.fromAddress = fromAddress;
        this.recoveryMode = recoveryMode;
    }

    @Override
    public void send(String to, String subject, String body) {
        try {
            deliver(to, subject, body);
        } catch (RuntimeException e) {
            log.error("Error enviando correo to={} subject={} error={}", to, subject, e.getMessage());
        }
    }

    @Override
    public Delivery deliver(String to, String subject, String body) {
        // IMP-09. Antes que el "no configurado": en una restauración aislada el SMTP apunta a un buzón de prueba, y
        // aun así no tiene que salir nada. Lanza también desde send(), que lo traga y lo deja en el log.
        recoveryMode.requireInactive("el envío de correo");
        if (mailHost == null || mailHost.isBlank()) {
            log.warn("Correo no enviado (SMTP no configurado) to={} subject={}", to, subject);
            return Delivery.NOT_CONFIGURED;
        }

        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(fromAddress);
        message.setTo(to);
        message.setSubject(subject);
        message.setText(body);
        mailSender.send(message);
        log.info("Correo enviado to={} subject={}", to, subject);
        return Delivery.SENT;
    }
}
