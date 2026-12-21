package org.uvo.uvostore.config;

import cl.transbank.common.IntegrationApiKeys;
import cl.transbank.common.IntegrationCommerceCodes;
import org.springframework.core.env.PropertyResolver;
import org.uvo.uvostore.security.IpRanges;
import org.uvo.uvostore.entity.payment.enums.PaymentGatewayType;
import org.uvo.uvostore.service.payment.PaymentPlatformPolicy;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * PROD-08a. Qué configuración no sirve para un despliegue de verdad, y por qué.
 *
 * <p>Cada secreto ya se validaba por su cuenta ({@code RequiredSecret}, {@code EncryptionKeyHolder},
 * {@code ShippingCarrierPolicy}), pero los valores por defecto de {@code application.properties} son los de
 * DESARROLLO y nada impedía arrancar con ellos en producción: enlaces {@code http://...:5173} en los correos,
 * Webpay cobrando en el sandbox, imágenes en una carpeta que se pierde con el contenedor, correo que se omite
 * en silencio, Swagger publicando el mapa de la API. Aquí se decide, en un solo sitio, qué de eso es un
 * <b>error</b> (el contexto no levanta) y qué es una <b>advertencia</b> (una línea en el log).
 *
 * <p>Las reglas solo se aplican fuera de {@link AppEnvironment#DEVELOPMENT}; {@code staging} tiene las mismas
 * que {@code production} salvo la de Webpay, porque probar contra el sandbox es justo para lo que existe.
 *
 * <p>IMP-02. Las credenciales de Webpay solo se exigen si la plataforma lo ofrece ({@code WEBPAY_ENABLED=true}): salir
 * sin Webpay ya no obliga a rellenarlas con valores ficticios, y el mismo interruptor impide que una tienda lo active
 * ({@link PaymentPlatformPolicy}). IMP-07 extendió el interruptor a Stripe y MercadoPago ({@code STRIPE_ENABLED},
 * {@code MERCADOPAGO_ENABLED}), con la misma exigencia de estar escrito. La matriz completa por ambiente está en
 * {@code docs/configuracion-ambientes.md}.
 *
 * <p>Es una función pura a propósito, como {@code SentryBootstrap}: recibe las propiedades, el entorno del
 * proceso (los {@code SENTRY_*} se leen con {@code System.getenv} y Spring no los ve) y la base por un
 * {@link Supplier}, que en desarrollo no se llega a llamar. Quien la aplica al arrancar es
 * {@link ProductionConfigurationCheck}.
 */
public final class ProductionConfigurationRules {

    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");

    private ProductionConfigurationRules() {
    }

    /** Lo que se encontró. Los errores impiden el arranque; las advertencias solo se registran. */
    public record Findings(List<String> errors, List<String> warnings) {

        public Findings {
            errors = List.copyOf(errors);
            warnings = List.copyOf(warnings);
        }
    }

    public static Findings check(AppEnvironment environment, PropertyResolver properties,
                                 UnaryOperator<String> processEnv, Supplier<DatabaseRole> database) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        // IMP-09. Permitido en todos los ambientes (es lo que levanta una restauración aislada), pero siempre visible:
        // una instalación que se quedó en modo recuperación no cobra, no despacha y no avisa a nadie.
        if (bool(properties, RecoveryModePolicy.PROPERTY, false)) {
            warnings.add("APP_RECOVERY_MODE=true: modo recuperación. Los trabajos programados están detenidos, no sale "
                    + "nada al POS, al correo ni a las pasarelas, y el checkout y los webhooks responden 503. Solo para "
                    + "una restauración aislada; se apaga después de conciliar (docs/recuperacion.md).");
        }

        if (!environment.isStrict()) {
            // La red para el olvido de la señal: un dominio de plataforma de verdad es lo más parecido a un
            // despliegue que se puede ver desde aquí sin adivinar nada más.
            // IMP-02: el ambiente ya no puede faltar (AppEnvironment.parse), así que esto solo atrapa un
            // development escrito a propósito en algo que parece un despliegue.
            String domain = text(properties, "app.public-url.platform-domain", "localhost");
            if (!isLocalDomain(domain)) {
                warnings.add("PUBLIC_PLATFORM_DOMAIN es '" + domain + "', que parece un despliegue, pero "
                        + "APP_ENVIRONMENT=development: las comprobaciones de producción NO se aplican. "
                        + "Si esto es un despliegue, pon APP_ENVIRONMENT=production (o staging).");
            }
            return new Findings(errors, warnings);
        }

        publicUrls(properties, errors);
        boolean webpayEnabled = gatewaySwitch(PaymentGatewayType.WEBPAY, properties, errors);
        gatewaySwitch(PaymentGatewayType.STRIPE, properties, errors);
        gatewaySwitch(PaymentGatewayType.MERCADOPAGO, properties, errors);
        if (environment == AppEnvironment.PRODUCTION && webpayEnabled) {
            webpay(properties, errors);
        }
        gatewayApiBases(properties, errors);
        deferredSurfaces(properties, errors);
        storage(properties, errors);
        mail(properties, errors);
        swagger(properties, errors);
        storeSmtpRelay(properties, errors);
        platformNetworks(properties, errors);
        metricsToken(properties, errors, warnings);
        encryptionKey(properties, errors);
        sentry(environment, processEnv, errors, warnings);
        databaseRole(properties, database, errors);

        if (!bool(properties, "app.pos.enabled", false)) {
            warnings.add("POS_ENABLED=false: la integración con UvoPOS está apagada, así que no se notifica ninguna "
                    + "venta ni se acepta el catálogo del POS. Es lo esperado hasta que POS-1 confirme el contrato.");
        } else if (text(properties, "app.pos.entitlement.public-keys", "").isBlank()) {
            warnings.add("POS_ENTITLEMENT_PUBLIC_KEYS está vacío: la tienda no acepta el derecho de uso de AlfozAPI, así "
                    + "que no aplica el cobro de la suscripción (F3). Copia la llave pública que imprime AlfozAPI.");
        }
        if (text(properties, "app.rate-limit.trusted-proxies", "").isBlank()) {
            warnings.add("RATE_LIMIT_TRUSTED_PROXIES está vacío: si hay un proxy inverso delante, todos los clientes "
                    + "comparten un contador y el login se corta a los 5 intentos del conjunto. Pon la IP o el CIDR "
                    + "del proxy.");
        }
        serverAddress(properties, warnings);
        return new Findings(errors, warnings);
    }

    // IMP-05 (C03). El backend va detrás de nginx en el mismo servidor: escuchar en todas las interfaces deja el
    // puerto alcanzable sin pasar por el proxy (sin sus cabeceras, sin el rechazo de hosts y con un X-Forwarded-For
    // que nadie filtró). Advertencia y no error: el firewall puede estar cerrándolo, y eso no se ve desde aquí.
    // Solo se aceptan literales de loopback o de red privada; un nombre que no sea localhost se trata como público
    // porque resolverlo aquí sería adivinar.
    private static void serverAddress(PropertyResolver properties, List<String> warnings) {
        String address = text(properties, "server.address", "").trim();
        if (!isLoopbackOrPrivate(address)) {
            warnings.add("SERVER_ADDRESS es '" + (address.isEmpty() ? "(vacío: todas las interfaces)" : address)
                    + "': el backend queda alcanzable sin pasar por nginx. Usa 127.0.0.1 detrás del proxy del "
                    + "mismo servidor (ops/servidor/uvostore.env.example) o una dirección de la red privada.");
        }
    }

    static boolean isLoopbackOrPrivate(String address) {
        if (address.equalsIgnoreCase("localhost")) {
            return true;
        }
        if (!IPV4.matcher(address).matches() && !address.contains(":")) {
            return false;
        }
        try {
            // Con un literal no hay consulta DNS.
            InetAddress ip = InetAddress.getByName(address);
            return ip.isLoopbackAddress() || ip.isSiteLocalAddress();
        } catch (UnknownHostException e) {
            return false;
        }
    }

    private static void publicUrls(PropertyResolver properties, List<String> errors) {
        requireHttps(text(properties, "app.public-url.storefront", ""), "PUBLIC_STOREFRONT_URL", errors);
        requireHttps(text(properties, "app.public-url.api", ""), "PUBLIC_API_URL", errors);

        String domain = text(properties, "app.public-url.platform-domain", "localhost");
        if (isLocalDomain(domain)) {
            errors.add("PUBLIC_PLATFORM_DOMAIN es '" + domain + "': cada tienda vive en <slug>.<dominio>, y con un "
                    + "dominio local, una IP o un nombre sin punto ningún enlace de correo ni retorno de pasarela "
                    + "llega a la tienda. Pon el dominio público de la plataforma, por ejemplo uvostore.cl.");
        }
    }

    private static void requireHttps(String template, String envVar, List<String> errors) {
        if (!template.trim().toLowerCase(Locale.ROOT).startsWith("https://")) {
            errors.add(envVar + " es '" + template + "' y no usa https: esa dirección va en correos y en los retornos "
                    + "de las pasarelas de pago. En producción es https://{host}.");
        }
    }

    /**
     * IMP-02 / IMP-07. Si la plataforma ofrece una pasarela es una decisión de alcance: fuera de development tiene que
     * estar escrita. Devuelve si está activada; vacío o mal escrito es un error y cuenta como apagada.
     */
    private static boolean gatewaySwitch(PaymentGatewayType gateway, PropertyResolver properties, List<String> errors) {
        String envVar = PaymentPlatformPolicy.envVar(gateway);
        String label = PaymentPlatformPolicy.label(gateway);
        String configured = text(properties, PaymentPlatformPolicy.property(gateway), "");
        try {
            Optional<Boolean> explicit = PaymentPlatformPolicy.parse(gateway, configured);
            if (explicit.isEmpty()) {
                String whenTrue = gateway == PaymentGatewayType.WEBPAY
                        ? " (y las credenciales de producción de Transbank)"
                        : " (solo con la pasarela homologada: docs/homologacion-pagos.md)";
                errors.add(envVar + " está vacío: fuera de development hay que decir si la plataforma ofrece "
                        + label + ". Pon " + envVar + "=true" + whenTrue + " o " + envVar + "=false (ninguna "
                        + "tienda podrá activarla ni cobrar con ella).");
                return false;
            }
            return explicit.get();
        } catch (IllegalArgumentException e) {
            errors.add(e.getMessage() + " Pon " + envVar + "=true o " + envVar + "=false.");
            return false;
        }
    }

    /**
     * Las credenciales del sandbox se comparan con las del propio SDK y no con literales copiados: son las que
     * {@code application.properties} trae por defecto para que el desarrollo funcione sin configurar nada.
     *
     * <p>Y el ambiente se exige <b>exacto</b> porque {@code WebpayServiceImpl} trata cualquier valor distinto de
     * {@code production} como integración: con una errata ({@code produccion}) la tienda cobraba en el sandbox,
     * marcaba las órdenes como pagadas y no entraba ni un peso.
     */
    private static void webpay(PropertyResolver properties, List<String> errors) {
        String environment = text(properties, "webpay.environment", "integration").trim();
        if (!"production".equalsIgnoreCase(environment)) {
            errors.add("WEBPAY_ENVIRONMENT es '" + environment + "': Webpay cobra en el sandbox de Transbank, y una "
                    + "orden pagada ahí queda como pagada sin que entre dinero. En producción es "
                    + "WEBPAY_ENVIRONMENT=production.");
        }
        if (IntegrationCommerceCodes.WEBPAY_PLUS_MALL.equals(text(properties, "webpay.parent-commerce-code", "").trim())) {
            errors.add("WEBPAY_PARENT_COMMERCE_CODE es el código público del sandbox de Transbank. Pon el código de "
                    + "comercio padre que Transbank emitió para la plataforma.");
        }
        if (IntegrationApiKeys.WEBPAY.equals(text(properties, "webpay.api-key", "").trim())) {
            errors.add("WEBPAY_API_KEY es la clave pública del sandbox de Transbank. Pon la clave de producción que "
                    + "Transbank emitió para la plataforma.");
        }
    }

    /**
     * GAP-08. Las tres direcciones existen para que el E2E hable con dobles de las pasarelas
     * ({@link GatewayApiBaseConfig}). Con cualquiera de ellas puesta, los cobros, las consultas y las devoluciones
     * van a otro servidor; por eso también se rechazan en staging, que se prueba contra el sandbox real.
     */
    private static void gatewayApiBases(PropertyResolver properties, List<String> errors) {
        for (String[] gateway : new String[][]{
                {"stripe.api-base", "STRIPE_API_BASE"},
                {"webpay.api-base", "WEBPAY_API_BASE"},
                {"mercadopago.api-base", "MERCADOPAGO_API_BASE"}}) {
            String value = text(properties, gateway[0], "").trim();
            if (!value.isEmpty()) {
                errors.add(gateway[1] + " es '" + value + "': manda los cobros, las consultas y las devoluciones de la "
                        + "pasarela a otro servidor. Solo existe para las pruebas E2E; déjala vacía fuera de development.");
            }
        }
    }

    /**
     * IMP-02 (C15). Las cuentas de comprador y los transportistas con API están fuera del alcance de la salida: el
     * storefront no tiene pantallas de cuenta y los cotizadores no están homologados ({@code CustomerAccountsPolicy},
     * {@code ShippingCarrierPolicy}). Por defecto ya vienen apagados; esto impide encenderlos por descuido en un
     * ambiente real. Habilitarlos más adelante exige cambiar esta regla a propósito, una vez homologados.
     */
    private static void deferredSurfaces(PropertyResolver properties, List<String> errors) {
        if (bool(properties, "app.customer-accounts.enabled", false)) {
            errors.add("CUSTOMER_ACCOUNTS_ENABLED está activado: las cuentas de comprador están fuera del alcance de "
                    + "la salida (el storefront no tiene pantallas de cuenta ni recuperación de contraseña). Quítalo o "
                    + "ponlo en false.");
        }
        String carriers = text(properties, "app.shipping.carriers.enabled", "").trim();
        if (!carriers.isEmpty()) {
            errors.add("SHIPPING_CARRIERS_ENABLED es '" + carriers + "': los transportistas con cotización por API "
                    + "están fuera del alcance de la salida porque no están homologados. Déjalo vacío; los métodos "
                    + "de despacho con tarifa propia siguen funcionando.");
        }
    }

    private static void storage(PropertyResolver properties, List<String> errors) {
        String driver = text(properties, "app.storage.driver", "local").trim().toLowerCase(Locale.ROOT);
        if (driver.equals("local")) {
            String uploadDir = text(properties, "app.upload-dir", "uploads");
            if (!isAbsolute(uploadDir)) {
                errors.add("APP_UPLOAD_DIR es '" + uploadDir + "', una ruta relativa: queda dentro del directorio de "
                        + "trabajo del proceso, y en un contenedor las imágenes subidas se pierden con cada despliegue. "
                        + "Pon la ruta absoluta de un volumen persistente, o usa APP_STORAGE_DRIVER=s3.");
            }
        } else if (driver.equals("s3")) {
            if (text(properties, "app.storage.s3.bucket", "").isBlank()) {
                errors.add("APP_STORAGE_S3_BUCKET está vacío con APP_STORAGE_DRIVER=s3: la primera imagen que se suba "
                        + "fallará. Pon el bucket donde se guardan las imágenes.");
            }
            s3ImagesOverHttps(properties, errors);
        }
    }

    /**
     * GAP-13. La CSP de la SPA (frontend/csp.ts) solo deja cargar imágenes del mismo origen o por https. La URL
     * pública de una imagen en S3 sale de la base pública, si no del endpoint, y si no de amazonaws (siempre https),
     * igual que en {@code S3FileStorageServiceImpl.publicUrl}: con http, ninguna imagen de la tienda se vería.
     */
    private static void s3ImagesOverHttps(PropertyResolver properties, List<String> errors) {
        String publicBase = text(properties, "app.storage.s3.public-base-url", "").trim();
        String endpoint = text(properties, "app.storage.s3.endpoint", "").trim();
        String envVar = !publicBase.isEmpty() ? "APP_STORAGE_S3_PUBLIC_BASE_URL" : "APP_STORAGE_S3_ENDPOINT";
        String base = !publicBase.isEmpty() ? publicBase : endpoint;
        if (!base.isEmpty() && !base.toLowerCase(Locale.ROOT).startsWith("https://")) {
            errors.add(envVar + " es '" + base + "' y no usa https: las imágenes se publican con esa dirección, y la "
                    + "política de seguridad de la tienda solo carga imágenes por https. Usa una dirección https.");
        }
    }

    private static void mail(PropertyResolver properties, List<String> errors) {
        if (text(properties, "spring.mail.host", "").isBlank()) {
            errors.add("MAIL_HOST está vacío: el correo se omite en silencio, así que no llegan las invitaciones de "
                    + "administrador, los restablecimientos de contraseña ni las confirmaciones de compra. Configura "
                    + "el relay SMTP (MAIL_HOST, MAIL_USERNAME, MAIL_PASSWORD, MAIL_SMTP_AUTH=true).");
        }
    }

    private static void swagger(PropertyResolver properties, List<String> errors) {
        if (bool(properties, "app.swagger.enabled", true)) {
            errors.add("SWAGGER_ENABLED no es false: /swagger-ui.html y /v3/api-docs son públicos y publican el mapa "
                    + "completo de la API, incluida la de plataforma. Pon SWAGGER_ENABLED=false.");
        }
    }

    /**
     * V49. El relay local deja que el panel de una tienda apunte su SMTP a la red interna, a cualquier puerto y sin TLS:
     * es para el doble SMTP del E2E, no para un servidor con tiendas reales.
     */
    private static void storeSmtpRelay(PropertyResolver properties, List<String> errors) {
        if (bool(properties, "app.mail.store-smtp.allow-local-relay", false)) {
            errors.add("MAIL_STORE_SMTP_ALLOW_LOCAL_RELAY es true: una tienda podría hacer que el servidor abra "
                    + "conexiones a la red interna con su SMTP. Pon MAIL_STORE_SMTP_ALLOW_LOCAL_RELAY=false.");
        }
    }

    /**
     * POS-6. La API de plataforma crea tiendas: solo se llama desde la red privada. Un {@code /0} en la lista la abre
     * a todo Internet, que es justo lo que la lista existe para impedir. Las entradas mal escritas no se miran aquí:
     * {@code PlatformNetworkPolicy} ya impide el arranque por ellas.
     */
    private static void platformNetworks(PropertyResolver properties, List<String> errors) {
        String networks = text(properties, "app.platform.allowed-networks", "");
        if (IpRanges.parseLenient(networks, entry -> { }).coversEverything()) {
            errors.add("PLATFORM_ALLOWED_NETWORKS es '" + networks + "' e incluye un rango /0: la API de plataforma, "
                    + "que crea tiendas, queda abierta a todo Internet. Pon solo la red privada desde la que llama "
                    + "UvoPOS, por ejemplo 10.0.0.0/8.");
        }
    }

    /**
     * PROD-15b. Sin token, {@code /actuator/prometheus} no existe ({@code MetricsAuthFilter}): no hay riesgo, pero
     * tampoco métricas, y las alertas de PROD-15c dependen de ellas. Con un token corto, la única defensa que queda
     * dentro de la red privada se adivina.
     */
    static final int METRICS_TOKEN_MIN_LENGTH = 32;

    private static void metricsToken(PropertyResolver properties, List<String> errors, List<String> warnings) {
        String token = text(properties, "app.metrics.token", "").trim();
        if (token.isEmpty()) {
            warnings.add("METRICS_TOKEN está vacío: /actuator/prometheus no existe y no hay métricas de pendientes ni "
                    + "de divergencias con el POS para alertar. Genera uno con: openssl rand -hex 32");
        } else if (token.length() < METRICS_TOKEN_MIN_LENGTH) {
            errors.add("METRICS_TOKEN tiene " + token.length() + " caracteres; hacen falta al menos "
                    + METRICS_TOKEN_MIN_LENGTH + ". Genera uno con: openssl rand -hex 32");
        }
    }

    private static void encryptionKey(PropertyResolver properties, List<String> errors) {
        // EncryptionKeyHolder solo avisa, porque en local cambiar la clave vuelve ilegibles las credenciales ya
        // cifradas. Una instalación de producción empieza vacía y no tiene esa excusa.
        if (RequiredSecret.LEGACY_ENCRYPTION_KEY.equals(text(properties, "app.encryption-key", ""))) {
            errors.add("APP_ENCRYPTION_KEY es el valor que estuvo commiteado en application.properties: está en el "
                    + "historial de git y no protege nada. Genera una nueva con: " + RequiredSecret.GENERATE_HINT);
        }
    }

    /**
     * Sin {@code SENTRY_ENVIRONMENT}, el SDK informa como {@code production}: un staging que la olvide mezcla sus
     * errores con los de producción. Se exige que coincida con {@code APP_ENVIRONMENT} solo si hay DSN, porque sin
     * DSN no se envía nada. Por la misma razón, con DSN también se exige {@code SENTRY_RELEASE} (IMP-03).
     */
    private static void sentry(AppEnvironment environment, UnaryOperator<String> processEnv,
                               List<String> errors, List<String> warnings) {
        String dsn = processEnv.apply(SentryBootstrap.ENV_DSN);
        if (dsn == null || dsn.isBlank()) {
            warnings.add("SENTRY_DSN está vacío: los errores del servidor solo quedan en el log local.");
            return;
        }
        String reported = processEnv.apply(SentryBootstrap.ENV_ENVIRONMENT);
        reported = reported == null || reported.isBlank() ? null : reported.trim();
        if (reported == null || !reported.equalsIgnoreCase(environment.label())) {
            errors.add("SENTRY_ENVIRONMENT es " + (reported == null ? "vacío (el SDK informa 'production')"
                    : "'" + reported + "'") + " y APP_ENVIRONMENT es '" + environment.label() + "': los errores "
                    + "se archivarían en otro ambiente. Pon SENTRY_ENVIRONMENT=" + environment.label()
                    + " como variable de entorno real del proceso (no en el .env).");
        }
        // IMP-03. Sin release, un error no se puede atribuir a un despliegue ni a un commit.
        String release = processEnv.apply(SentryBootstrap.ENV_RELEASE);
        if (release == null || release.isBlank()) {
            errors.add("SENTRY_RELEASE está vacío: los errores no se pueden atribuir a una versión. Pon "
                    + "SENTRY_RELEASE con el tag desplegado (el mismo que VITE_SENTRY_RELEASE del frontend) como "
                    + "variable de entorno real del proceso (no en el .env).");
        }
    }

    /**
     * §7.2: el rol de la aplicación no tiene DDL; las migraciones las aplica otro, el de {@code FLYWAY_USER}.
     * Las dos mitades hacen falta: sin rol de Flyway, el de la aplicación tiene que ser el dueño de las tablas para
     * migrarlas.
     */
    private static void databaseRole(PropertyResolver properties, Supplier<DatabaseRole> database,
                                     List<String> errors) {
        String flywayUser = text(properties, "app.flyway.user", "").trim();
        String appUser = text(properties, "spring.datasource.username", "").trim();
        if (flywayUser.isEmpty()) {
            errors.add("FLYWAY_USER está vacío: las migraciones corren con el rol de la aplicación, que entonces "
                    + "necesita permisos de DDL. Crea un rol propio para Flyway y ponlo en FLYWAY_USER y "
                    + "FLYWAY_PASSWORD (ver CLAUDE.md, PROD-08a).");
        } else if (flywayUser.equals(appUser)) {
            errors.add("FLYWAY_USER es el mismo rol que DB_USERNAME ('" + appUser + "'): separarlos es lo que deja a "
                    + "la aplicación sin permisos de DDL. Usa un rol distinto para cada uno.");
        }

        DatabaseRole role = database.get();
        if (role.superuser()) {
            errors.add("DB_USERNAME ('" + role.name() + "') es superusuario de PostgreSQL. La aplicación tiene que "
                    + "conectarse con un rol que solo lea y escriba datos (ver CLAUDE.md, PROD-08a).");
            return;
        }
        if (role.canCreateInSchema()) {
            errors.add("DB_USERNAME ('" + role.name() + "') puede crear objetos en el esquema. Quítale el permiso: "
                    + "REVOKE CREATE ON SCHEMA public FROM " + role.name() + ".");
        }
        if (role.ownsTables()) {
            errors.add("DB_USERNAME ('" + role.name() + "') es dueño de tablas del esquema, y el dueño puede alterarlas "
                    + "o borrarlas. Pásalas al rol de Flyway: REASSIGN OWNED BY " + role.name() + " TO <rol de Flyway>.");
        }
    }

    static boolean isLocalDomain(String domain) {
        String host = domain == null ? "" : domain.trim().toLowerCase(Locale.ROOT);
        return host.isEmpty()
                || host.equals("localhost")
                || host.endsWith(".localhost")
                || !host.contains(".")
                || IPV4.matcher(host).matches();
    }

    private static boolean isAbsolute(String path) {
        try {
            return Path.of(path.trim()).isAbsolute();
        } catch (InvalidPathException e) {
            return false;
        }
    }

    private static String text(PropertyResolver properties, String key, String fallback) {
        String value = properties.getProperty(key);
        return value == null ? fallback : value;
    }

    /** Con la misma conversión que usa Spring para inyectarlo: {@code yes} y {@code on} también son verdadero. */
    private static boolean bool(PropertyResolver properties, String key, boolean fallback) {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return Boolean.TRUE.equals(properties.getProperty(key, Boolean.class));
    }
}
