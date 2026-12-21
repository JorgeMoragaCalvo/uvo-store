package org.uvo.uvostore.service.mail;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * V49. Las propiedades del correo por tienda, leídas en un solo lugar. {@code allow-local-relay} es solo para
 * desarrollo y E2E; {@code ProductionConfigurationRules} no deja arrancar staging ni producción con él encendido.
 */
@Component
public class StoreMailPolicy {

    private final boolean allowLocalRelay;
    private final int connectTimeoutMs;
    private final int readTimeoutMs;
    private final String platformLocalPart;
    private final String platformFrom;
    private final String platformHost;

    public StoreMailPolicy(@Value("${app.mail.store-smtp.allow-local-relay:false}") boolean allowLocalRelay,
                           @Value("${app.mail.store-smtp.connect-timeout-ms:5000}") int connectTimeoutMs,
                           @Value("${app.mail.store-smtp.read-timeout-ms:10000}") int readTimeoutMs,
                           @Value("${app.mail.platform-service.local-part:no-reply}") String platformLocalPart,
                           @Value("${app.mail.from:no-reply@uvostore.cl}") String platformFrom,
                           @Value("${spring.mail.host:}") String platformHost) {
        this.allowLocalRelay = allowLocalRelay;
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
        this.platformLocalPart = platformLocalPart;
        this.platformFrom = platformFrom;
        this.platformHost = platformHost;
    }

    public boolean allowLocalRelay() {
        return allowLocalRelay;
    }

    public int connectTimeoutMs() {
        return connectTimeoutMs;
    }

    public int readTimeoutMs() {
        return readTimeoutMs;
    }

    public String platformLocalPart() {
        return platformLocalPart;
    }

    public String platformFrom() {
        return platformFrom;
    }

    /** Sin host, el servicio de la plataforma no puede enviar (desarrollo sin SMTP). */
    public boolean platformConfigured() {
        return platformHost != null && !platformHost.isBlank();
    }
}
