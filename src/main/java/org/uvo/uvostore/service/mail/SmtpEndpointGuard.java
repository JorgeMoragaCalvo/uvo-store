package org.uvo.uvostore.service.mail;

import org.springframework.stereotype.Component;
import org.uvo.uvostore.entity.mail.enums.SmtpSecurity;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * V56. Qué SMTP puede configurar una tienda. Lo escribe el panel de la tienda y se conecta desde el servidor, así que
 * sin límites sería una forma de hacer que el backend abra conexiones a la red interna. Se exige:
 * <ul>
 *   <li>un puerto de correo (25, 465, 587, 2525);</li>
 *   <li>que el nombre resuelva solo a direcciones públicas (ni loopback, ni privadas, ni enlace local, ni CGNAT);</li>
 *   <li>cifrado ({@code STARTTLS} o {@code SSL}): la contraseña viaja en esa conexión.</li>
 * </ul>
 * {@code app.mail.store-smtp.allow-local-relay} levanta las tres, para el doble SMTP del E2E en 127.0.0.1.
 *
 * <p>Se comprueba al guardar y otra vez al enviar. Queda un resquicio conocido: un DNS que cambie de respuesta entre esta
 * comprobación y la conexión de JavaMail; los puertos permitidos acotan lo que se puede alcanzar así.
 */
@Component
public class SmtpEndpointGuard {

    static final Set<Integer> MAIL_PORTS = Set.of(25, 465, 587, 2525);
    private static final Pattern HOST = Pattern.compile("^[A-Za-z0-9]([A-Za-z0-9.-]{0,251}[A-Za-z0-9])?$");

    private final StoreMailPolicy policy;

    public SmtpEndpointGuard(StoreMailPolicy policy) {
        this.policy = policy;
    }

    /**
     * Lo que impide usar ese servidor, en palabras para el administrador de la tienda, o vacío si se puede.
     *
     * @throws UnknownHostException si el nombre no resuelve (puede ser pasajero: al enviar se reintenta)
     */
    public Optional<String> violation(String host, Integer port, SmtpSecurity security) throws UnknownHostException {
        if (host == null || !HOST.matcher(host).matches()) {
            return Optional.of("El servidor SMTP no es un nombre válido.");
        }
        if (port == null) {
            return Optional.of("Falta el puerto del servidor SMTP.");
        }
        if (policy.allowLocalRelay()) {
            return Optional.empty();
        }
        if (!MAIL_PORTS.contains(port)) {
            return Optional.of("El puerto " + port + " no es de correo. Usa 587 (STARTTLS), 465 (SSL), 25 o 2525.");
        }
        if (security == null || security == SmtpSecurity.NONE) {
            return Optional.of("El servidor SMTP tiene que usar STARTTLS o SSL: la contraseña viaja por esa conexión.");
        }
        for (InetAddress address : InetAddress.getAllByName(host)) {
            if (!isPublic(address)) {
                return Optional.of("El servidor SMTP tiene que estar en Internet: " + host
                        + " apunta a una dirección interna.");
            }
        }
        return Optional.empty();
    }

    static boolean isPublic(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        byte[] b = address.getAddress();
        if (address instanceof Inet4Address) {
            int first = b[0] & 0xff;
            int second = b[1] & 0xff;
            if (first == 0 || first >= 240) {
                return false;
            }
            // CGNAT 100.64.0.0/10.
            return !(first == 100 && second >= 64 && second <= 127);
        }
        if (address instanceof Inet6Address) {
            // ULA fc00::/7.
            return (b[0] & 0xfe) != 0xfc;
        }
        return true;
    }
}
