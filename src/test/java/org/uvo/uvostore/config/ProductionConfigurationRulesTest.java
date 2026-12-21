package org.uvo.uvostore.config;

import cl.transbank.common.IntegrationApiKeys;
import cl.transbank.common.IntegrationCommerceCodes;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.mock.env.MockEnvironment;
import org.uvo.uvostore.config.ProductionConfigurationRules.Findings;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * PROD-08a. Qué configuración impide el arranque fuera de desarrollo y qué solo deja una advertencia.
 *
 * <p>JUnit puro: las reglas son una función de las propiedades, del entorno del proceso y del rol de la base. La
 * base de comparación es una configuración de producción completa, sin errores ni advertencias; cada caso le
 * cambia una sola cosa. Los defaults de desarrollo se leen del {@code application.properties} de verdad, para que
 * un default nuevo e inseguro no pase sin que nadie lo vea.
 */
class ProductionConfigurationRulesTest {

    private static final String UPLOAD_DIR =
            Path.of(System.getProperty("java.io.tmpdir"), "uvostore-subidas").toAbsolutePath().toString();
    private static final String SENTRY_DSN = "https://clave@sentry.example/1";
    private static final DatabaseRole APP_ROLE = new DatabaseRole("uvostore_app", false, false, false);

    @Test
    @DisplayName("Una configuración de producción completa no tiene errores ni advertencias")
    void aCompleteProductionConfigurationHasNoErrors() {
        Findings findings = check(AppEnvironment.PRODUCTION, production(), sentry("production"), APP_ROLE);

        assertThat(findings.errors()).isEmpty();
        assertThat(findings.warnings()).isEmpty();
    }

    static Stream<Arguments> developmentDefaults() {
        return Stream.of(
                row("PUBLIC_STOREFRONT_URL", "app.public-url.storefront", "http://{host}:5173"),
                row("PUBLIC_API_URL", "app.public-url.api", "http://{host}:8080"),
                row("PUBLIC_PLATFORM_DOMAIN", "app.public-url.platform-domain", "localhost"),
                row("PUBLIC_PLATFORM_DOMAIN", "app.public-url.platform-domain", "demo.localhost"),
                row("PUBLIC_PLATFORM_DOMAIN", "app.public-url.platform-domain", "192.168.1.10"),
                row("PUBLIC_PLATFORM_DOMAIN", "app.public-url.platform-domain", "intranet"),
                row("WEBPAY_ENVIRONMENT", "webpay.environment", "integration"),
                row("WEBPAY_ENVIRONMENT", "webpay.environment", "produccion"),
                row("WEBPAY_PARENT_COMMERCE_CODE", "webpay.parent-commerce-code", IntegrationCommerceCodes.WEBPAY_PLUS_MALL),
                row("WEBPAY_API_KEY", "webpay.api-key", IntegrationApiKeys.WEBPAY),
                row("APP_UPLOAD_DIR", "app.upload-dir", "uploads"),
                Arguments.of("APP_STORAGE_S3_BUCKET", Map.of("app.storage.driver", "s3", "app.storage.s3.bucket", "")),
                // GAP-13: la CSP de la SPA solo carga imágenes por https.
                Arguments.of("APP_STORAGE_S3_PUBLIC_BASE_URL", Map.of("app.storage.driver", "s3",
                        "app.storage.s3.bucket", "imagenes", "app.storage.s3.public-base-url", "http://cdn.tienda.cl")),
                Arguments.of("APP_STORAGE_S3_ENDPOINT", Map.of("app.storage.driver", "s3",
                        "app.storage.s3.bucket", "imagenes", "app.storage.s3.endpoint", "http://minio:9000")),
                row("MAIL_HOST", "spring.mail.host", ""),
                row("SWAGGER_ENABLED", "app.swagger.enabled", "true"),
                row("SWAGGER_ENABLED", "app.swagger.enabled", "on"),
                // V56: el relay local del SMTP de las tiendas es solo para el E2E.
                row("MAIL_STORE_SMTP_ALLOW_LOCAL_RELAY", "app.mail.store-smtp.allow-local-relay", "true"),
                row("APP_ENCRYPTION_KEY", "app.encryption-key", RequiredSecret.LEGACY_ENCRYPTION_KEY),
                row("FLYWAY_USER", "app.flyway.user", ""),
                row("FLYWAY_USER", "app.flyway.user", "uvostore_app"),
                // GAP-08: los dobles del E2E.
                row("STRIPE_API_BASE", "stripe.api-base", "http://127.0.0.1:18089/stripe"),
                row("WEBPAY_API_BASE", "webpay.api-base", "http://127.0.0.1:18089/webpay"),
                row("MERCADOPAGO_API_BASE", "mercadopago.api-base", "http://127.0.0.1:18089/mercadopago"),
                // IMP-02: la decisión de ofrecer Webpay tiene que estar escrita, y bien escrita.
                row("WEBPAY_ENABLED", "webpay.enabled", ""),
                row("WEBPAY_ENABLED", "webpay.enabled", "si"),
                // IMP-07: la misma regla para las otras dos pasarelas.
                row("STRIPE_ENABLED", "stripe.enabled", ""),
                row("STRIPE_ENABLED", "stripe.enabled", "on"),
                row("MERCADOPAGO_ENABLED", "mercadopago.enabled", ""),
                row("MERCADOPAGO_ENABLED", "mercadopago.enabled", "1"),
                // IMP-02 (C15): superficies fuera del alcance de la salida.
                row("CUSTOMER_ACCOUNTS_ENABLED", "app.customer-accounts.enabled", "true"),
                row("SHIPPING_CARRIERS_ENABLED", "app.shipping.carriers.enabled", "CHILEXPRESS"));
    }

    @Test
    @DisplayName("GAP-13: con S3, manda la base pública; un endpoint interno por http no importa si ella es https")
    void theS3PublicBaseWinsOverTheEndpoint() {
        MockEnvironment properties = production();
        properties.setProperty("app.storage.driver", "s3");
        properties.setProperty("app.storage.s3.bucket", "imagenes");
        properties.setProperty("app.storage.s3.endpoint", "http://minio:9000");
        properties.setProperty("app.storage.s3.public-base-url", "https://cdn.tienda.cl");

        assertThat(check(AppEnvironment.PRODUCTION, properties, sentry("production"), APP_ROLE).errors()).isEmpty();
    }

    @Test
    @DisplayName("Staging tampoco acepta desviar una pasarela a otro servidor")
    void stagingRejectsAGatewayApiBase() {
        MockEnvironment properties = production();
        properties.setProperty("webpay.api-base", "http://127.0.0.1:18089/webpay");

        assertThat(check(AppEnvironment.STAGING, properties, sentry("staging"), APP_ROLE).errors())
                .singleElement().asString().startsWith("WEBPAY_API_BASE");
    }

    @Test
    @DisplayName("IMP-02: el desvío a los dobles se rechaza también en producción y con Webpay apagado")
    void aGatewayApiBaseIsRejectedEvenWithWebpayOff() {
        MockEnvironment properties = production();
        properties.setProperty("webpay.enabled", "false");
        properties.setProperty("webpay.api-base", "http://127.0.0.1:18089/webpay");
        properties.setProperty("stripe.api-base", "http://127.0.0.1:18089/stripe");

        assertThat(check(AppEnvironment.PRODUCTION, properties, sentry("production"), APP_ROLE).errors())
                .hasSize(2)
                .anySatisfy(error -> assertThat(error).startsWith("WEBPAY_API_BASE"))
                .anySatisfy(error -> assertThat(error).startsWith("STRIPE_API_BASE"));
    }

    @Test
    @DisplayName("IMP-02: producción sin Webpay no exige sus credenciales, ni hacen falta valores ficticios")
    void productionWithoutWebpayNeedsNoWebpayCredentials() throws IOException {
        // Las del sandbox: con Webpay apagado no importan.
        MockEnvironment properties = production();
        properties.setProperty("webpay.enabled", "false");
        properties.setProperty("webpay.environment", "integration");
        properties.setProperty("webpay.parent-commerce-code", IntegrationCommerceCodes.WEBPAY_PLUS_MALL);
        properties.setProperty("webpay.api-key", IntegrationApiKeys.WEBPAY);

        assertThat(check(AppEnvironment.PRODUCTION, properties, sentry("production"), APP_ROLE).errors()).isEmpty();

        // Y sin tocar nada de Webpay: los defaults del application.properties de verdad.
        MockEnvironment shipped = shippedDefaults();
        MockEnvironment withoutWebpay = production();
        for (String key : new String[] {"webpay.environment", "webpay.parent-commerce-code", "webpay.api-key"}) {
            withoutWebpay.setProperty(key, shipped.getProperty(key));
        }
        withoutWebpay.setProperty("webpay.enabled", "FALSE");
        assertThat(check(AppEnvironment.PRODUCTION, withoutWebpay, sentry("production"), APP_ROLE).errors()).isEmpty();
    }

    @Test
    @DisplayName("IMP-02: producción con Webpay activado y mal configurado sigue sin arrancar")
    void productionWithWebpayStillRejectsTheSandbox() {
        MockEnvironment properties = production();
        properties.setProperty("webpay.enabled", "true");
        properties.setProperty("webpay.environment", "integration");
        properties.setProperty("webpay.parent-commerce-code", IntegrationCommerceCodes.WEBPAY_PLUS_MALL);
        properties.setProperty("webpay.api-key", IntegrationApiKeys.WEBPAY);

        assertThat(check(AppEnvironment.PRODUCTION, properties, sentry("production"), APP_ROLE).errors())
                .hasSize(3)
                .anySatisfy(error -> assertThat(error).startsWith("WEBPAY_ENVIRONMENT"))
                .anySatisfy(error -> assertThat(error).startsWith("WEBPAY_PARENT_COMMERCE_CODE"))
                .anySatisfy(error -> assertThat(error).startsWith("WEBPAY_API_KEY"));
    }

    @Test
    @DisplayName("IMP-02: staging también exige decidir Webpay, y un valor ambiguo no vale")
    void stagingAlsoNeedsTheWebpaySwitch() {
        for (String value : new String[] {"", "  ", "yes", "1", "activado"}) {
            MockEnvironment properties = production();
            properties.setProperty("webpay.enabled", value);

            assertThat(check(AppEnvironment.STAGING, properties, sentry("staging"), APP_ROLE).errors())
                    .as("WEBPAY_ENABLED='%s'", value)
                    .singleElement().asString().startsWith("WEBPAY_ENABLED").contains("true").contains("false");
        }
    }

    @Test
    @DisplayName("IMP-02 (C15): las cuentas de comprador y los transportistas no se encienden en staging ni en producción")
    void theDeferredSurfacesStayOffOutsideDevelopment() {
        MockEnvironment properties = production();
        properties.setProperty("app.customer-accounts.enabled", "on");
        properties.setProperty("app.shipping.carriers.enabled", " CHILEXPRESS ");

        assertThat(check(AppEnvironment.STAGING, properties, sentry("staging"), APP_ROLE).errors())
                .hasSize(2)
                .anySatisfy(error -> assertThat(error).startsWith("CUSTOMER_ACCOUNTS_ENABLED"))
                .anySatisfy(error -> assertThat(error).startsWith("SHIPPING_CARRIERS_ENABLED").contains("CHILEXPRESS"));

        // Apagadas explícitamente, o sin escribir, no son errores.
        properties.setProperty("app.customer-accounts.enabled", "false");
        properties.setProperty("app.shipping.carriers.enabled", " ");
        assertThat(check(AppEnvironment.PRODUCTION, properties, sentry("production"), APP_ROLE).errors()).isEmpty();
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("developmentDefaults")
    @DisplayName("Cada valor de desarrollo es un error en producción, y el mensaje nombra la variable")
    void eachDevelopmentDefaultIsAnError(String envVar, Map<String, String> overrides) {
        MockEnvironment properties = production();
        overrides.forEach(properties::setProperty);

        Findings findings = check(AppEnvironment.PRODUCTION, properties, sentry("production"), APP_ROLE);

        assertThat(findings.errors()).singleElement().asString().startsWith(envVar);
    }

    @Test
    @DisplayName("Con los defaults de application.properties, producción lista todos los errores juntos")
    void allErrorsAreReportedTogether() throws IOException {
        Findings findings = check(AppEnvironment.PRODUCTION, shippedDefaults(), sentry("production"),
                new DatabaseRole("uvostore", true, true, true));

        assertThat(findings.errors())
                .anySatisfy(error -> assertThat(error).startsWith("PUBLIC_STOREFRONT_URL"))
                .anySatisfy(error -> assertThat(error).startsWith("PUBLIC_API_URL"))
                .anySatisfy(error -> assertThat(error).startsWith("PUBLIC_PLATFORM_DOMAIN"))
                // IMP-02: sin WEBPAY_ENABLED no se sabe si Webpay va, así que se pide decidirlo en vez de revisar
                // las credenciales; con WEBPAY_ENABLED=true saldrían los tres errores del sandbox (ver arriba).
                .anySatisfy(error -> assertThat(error).startsWith("WEBPAY_ENABLED"))
                // IMP-07: lo mismo con Stripe y MercadoPago.
                .anySatisfy(error -> assertThat(error).startsWith("STRIPE_ENABLED"))
                .anySatisfy(error -> assertThat(error).startsWith("MERCADOPAGO_ENABLED").contains("homologacion-pagos"))
                .anySatisfy(error -> assertThat(error).startsWith("APP_UPLOAD_DIR"))
                .anySatisfy(error -> assertThat(error).startsWith("MAIL_HOST"))
                .anySatisfy(error -> assertThat(error).startsWith("SWAGGER_ENABLED"))
                .anySatisfy(error -> assertThat(error).startsWith("FLYWAY_USER"))
                .anySatisfy(error -> assertThat(error).contains("superusuario"))
                .hasSize(11);
    }

    @Test
    @DisplayName("Los defaults de Webpay son las credenciales del sandbox del SDK")
    void theWebpaySandboxDefaultsAreTheSdkOnes() throws IOException {
        // Si Transbank cambia sus credenciales de integración y application.properties no, la regla dejaría de
        // reconocer el sandbox. Esto lo avisa.
        MockEnvironment defaults = shippedDefaults();

        assertThat(defaults.getProperty("webpay.parent-commerce-code")).isEqualTo(IntegrationCommerceCodes.WEBPAY_PLUS_MALL);
        assertThat(defaults.getProperty("webpay.api-key")).isEqualTo(IntegrationApiKeys.WEBPAY);
        // IMP-02: ni el ambiente ni la decisión sobre Webpay tienen valor por defecto.
        assertThat(defaults.getProperty("app.environment")).isEmpty();
        assertThat(defaults.getProperty("webpay.enabled")).isEmpty();
        assertThat(defaults.getProperty("stripe.enabled")).isEmpty();
        assertThat(defaults.getProperty("mercadopago.enabled")).isEmpty();
        // C15: lo diferido viene apagado.
        assertThat(defaults.getProperty("app.customer-accounts.enabled")).isEqualTo("false");
        assertThat(defaults.getProperty("app.shipping.carriers.enabled")).isEmpty();
    }

    @Test
    @DisplayName("Staging permite el sandbox de Webpay y nada más")
    void stagingAllowsTheWebpaySandboxButNothingElse() {
        MockEnvironment sandbox = production();
        sandbox.setProperty("webpay.environment", "integration");
        sandbox.setProperty("webpay.parent-commerce-code", IntegrationCommerceCodes.WEBPAY_PLUS_MALL);
        sandbox.setProperty("webpay.api-key", IntegrationApiKeys.WEBPAY);

        assertThat(check(AppEnvironment.STAGING, sandbox, sentry("staging"), APP_ROLE).errors()).isEmpty();
        assertThat(check(AppEnvironment.PRODUCTION, sandbox, sentry("production"), APP_ROLE).errors()).hasSize(3);

        sandbox.setProperty("app.public-url.storefront", "http://{host}:5173");
        assertThat(check(AppEnvironment.STAGING, sandbox, sentry("staging"), APP_ROLE).errors())
                .singleElement().asString().startsWith("PUBLIC_STOREFRONT_URL");
    }

    @Test
    @DisplayName("Un APP_ENVIRONMENT mal escrito o ausente impide el arranque, en vez de caer a development")
    void aTypoInAppEnvironmentFails() {
        assertThatThrownBy(() -> AppEnvironment.parse("prod"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APP_ENVIRONMENT")
                .hasMessageContaining("'prod'");
        assertThatThrownBy(() -> AppEnvironment.parse("produccion")).isInstanceOf(IllegalStateException.class);

        assertThat(AppEnvironment.parse(" Production ")).isEqualTo(AppEnvironment.PRODUCTION);
        assertThat(AppEnvironment.parse("staging")).isEqualTo(AppEnvironment.STAGING);
        assertThat(AppEnvironment.parse("development")).isEqualTo(AppEnvironment.DEVELOPMENT);

        // IMP-02: sin valor ya no se cae a development; el mensaje dice qué poner.
        for (String missing : new String[] {"", "   ", null}) {
            assertThatThrownBy(() -> AppEnvironment.parse(missing))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("APP_ENVIRONMENT no está definido")
                    .hasMessageContaining("APP_ENVIRONMENT=development");
        }
    }

    @Test
    @DisplayName("En development no se comprueba nada y no se consulta la base")
    void developmentChecksNothingAndNeverQueriesTheDatabase() throws IOException {
        Supplier<DatabaseRole> untouchable = () -> {
            throw new AssertionError("en development no se consulta la base");
        };

        Findings findings = ProductionConfigurationRules.check(AppEnvironment.DEVELOPMENT, shippedDefaults(),
                name -> null, untouchable);

        assertThat(findings.errors()).isEmpty();
        assertThat(findings.warnings()).isEmpty();
    }

    @Test
    @DisplayName("IMP-09: el modo recuperación se permite en todos los ambientes, pero siempre se advierte")
    void recoveryModeIsAllowedButAlwaysWarned() throws IOException {
        MockEnvironment strict = production().withProperty(RecoveryModePolicy.PROPERTY, "true");
        Findings production = check(AppEnvironment.PRODUCTION, strict, sentry("production"), APP_ROLE);
        assertThat(production.errors()).isEmpty();
        assertThat(production.warnings()).singleElement().asString().startsWith("APP_RECOVERY_MODE=true");

        MockEnvironment local = shippedDefaults().withProperty(RecoveryModePolicy.PROPERTY, "true");
        Findings development = ProductionConfigurationRules.check(AppEnvironment.DEVELOPMENT, local, name -> null,
                () -> APP_ROLE);
        assertThat(development.warnings()).singleElement().asString().startsWith("APP_RECOVERY_MODE=true");
    }

    @Test
    @DisplayName("APP_ENVIRONMENT=development con un dominio real advierte que parece un despliegue")
    void aDeploymentLookingConfigInDevelopmentWarns() {
        Findings findings = check(AppEnvironment.DEVELOPMENT, production(), name -> null, APP_ROLE);

        assertThat(findings.errors()).isEmpty();
        assertThat(findings.warnings()).singleElement().asString()
                .contains("uvostore.cl")
                .contains("APP_ENVIRONMENT=development")
                .contains("APP_ENVIRONMENT=production");
    }

    @Test
    @DisplayName("Sentry: con DSN, el ambiente que informa tiene que ser el de APP_ENVIRONMENT")
    void sentryReportsUnderTheRightEnvironment() {
        assertThat(check(AppEnvironment.STAGING, production(), sentry(null), APP_ROLE).errors())
                .singleElement().asString()
                .startsWith("SENTRY_ENVIRONMENT")
                .contains("'production'")
                .contains("SENTRY_ENVIRONMENT=staging");
        assertThat(check(AppEnvironment.PRODUCTION, production(), sentry("staging"), APP_ROLE).errors())
                .singleElement().asString().startsWith("SENTRY_ENVIRONMENT");
        assertThat(check(AppEnvironment.STAGING, production(), sentry("staging"), APP_ROLE).errors()).isEmpty();

        Findings withoutDsn = check(AppEnvironment.PRODUCTION, production(), name -> null, APP_ROLE);
        assertThat(withoutDsn.errors()).isEmpty();
        assertThat(withoutDsn.warnings()).singleElement().asString().startsWith("SENTRY_DSN");
    }

    @Test
    @DisplayName("IMP-03: con DSN, sin SENTRY_RELEASE no se puede atribuir un error a una versión")
    void sentryNeedsTheRelease() {
        for (String blank : new String[] {null, "", "  "}) {
            Map<String, String> env = new LinkedHashMap<>();
            env.put(SentryBootstrap.ENV_DSN, SENTRY_DSN);
            env.put(SentryBootstrap.ENV_ENVIRONMENT, "staging");
            env.put(SentryBootstrap.ENV_RELEASE, blank);

            assertThat(check(AppEnvironment.STAGING, production(), env::get, APP_ROLE).errors())
                    .singleElement().asString().startsWith("SENTRY_RELEASE").contains("tag");
        }
        // Sin DSN no se envía nada, así que tampoco hace falta la versión.
        assertThat(check(AppEnvironment.PRODUCTION, production(), name -> null, APP_ROLE).errors()).isEmpty();
        // En development nada se revisa.
        assertThat(check(AppEnvironment.DEVELOPMENT, new MockEnvironment(), name -> null, APP_ROLE).errors()).isEmpty();
    }

    @Test
    @DisplayName("El rol de la aplicación no puede tener DDL de ninguna de las tres formas")
    void theApplicationRoleHasNoDdl() {
        assertThat(check(AppEnvironment.PRODUCTION, production(), sentry("production"),
                new DatabaseRole("uvostore_app", true, true, true)).errors())
                .singleElement().asString().startsWith("DB_USERNAME").contains("superusuario");
        assertThat(check(AppEnvironment.PRODUCTION, production(), sentry("production"),
                new DatabaseRole("uvostore_app", false, true, false)).errors())
                .singleElement().asString().contains("REVOKE CREATE ON SCHEMA");
        assertThat(check(AppEnvironment.PRODUCTION, production(), sentry("production"),
                new DatabaseRole("uvostore_app", false, false, true)).errors())
                .singleElement().asString().contains("REASSIGN OWNED BY uvostore_app");
    }

    @Test
    @DisplayName("POS-6: la API de plataforma no se puede abrir a todo Internet con un /0")
    void thePlatformApiCannotBeOpenedToEveryone() {
        for (String everything : new String[] {"0.0.0.0/0", "10.0.0.0/8, ::/0"}) {
            MockEnvironment properties = production();
            properties.setProperty("app.platform.allowed-networks", everything);

            assertThat(check(AppEnvironment.PRODUCTION, properties, sentry("production"), APP_ROLE).errors())
                    .singleElement().asString().startsWith("PLATFORM_ALLOWED_NETWORKS").contains("/0");
            assertThat(check(AppEnvironment.STAGING, properties, sentry("staging"), APP_ROLE).errors())
                    .singleElement().asString().startsWith("PLATFORM_ALLOWED_NETWORKS");
        }

        // La red privada de siempre, y el default que se despacha, no son errores.
        MockEnvironment privateOnly = production();
        privateOnly.setProperty("app.platform.allowed-networks", "10.0.0.0/8,fc00::/7");
        assertThat(check(AppEnvironment.PRODUCTION, privateOnly, sentry("production"), APP_ROLE).errors()).isEmpty();
    }

    @Test
    @DisplayName("PROD-15b: sin METRICS_TOKEN solo se advierte; uno corto impide el arranque")
    void theMetricsTokenIsOptionalButNotWeak() {
        MockEnvironment without = production();
        without.setProperty("app.metrics.token", "");
        Findings missing = check(AppEnvironment.PRODUCTION, without, sentry("production"), APP_ROLE);
        assertThat(missing.errors()).isEmpty();
        assertThat(missing.warnings()).singleElement().asString().startsWith("METRICS_TOKEN").contains("openssl");

        MockEnvironment weak = production();
        weak.setProperty("app.metrics.token", "x".repeat(ProductionConfigurationRules.METRICS_TOKEN_MIN_LENGTH - 1));
        assertThat(check(AppEnvironment.STAGING, weak, sentry("staging"), APP_ROLE).errors())
                .singleElement().asString().startsWith("METRICS_TOKEN").contains("31 caracteres");

        MockEnvironment enough = production();
        enough.setProperty("app.metrics.token", "x".repeat(ProductionConfigurationRules.METRICS_TOKEN_MIN_LENGTH));
        assertThat(check(AppEnvironment.PRODUCTION, enough, sentry("production"), APP_ROLE).errors()).isEmpty();
    }

    @Test
    @DisplayName("Con el POS encendido y sin la llave del derecho de uso, advierte que no se aplica el cobro (F3)")
    void posWithoutEntitlementKeyWarns() {
        MockEnvironment properties = production();
        properties.setProperty("app.pos.entitlement.public-keys", "");
        Findings findings = check(AppEnvironment.PRODUCTION, properties, name -> null, APP_ROLE);
        assertThat(findings.errors()).isEmpty();
        assertThat(findings.warnings()).anyMatch(w -> w.contains("POS_ENTITLEMENT_PUBLIC_KEYS"));
    }

    @Test
    @DisplayName("Las advertencias no impiden el arranque")
    void theWarningsDoNotStopTheStartup() {
        MockEnvironment properties = production();
        properties.setProperty("app.pos.enabled", "false");
        properties.setProperty("app.rate-limit.trusted-proxies", "");

        Findings findings = check(AppEnvironment.PRODUCTION, properties, name -> null, APP_ROLE);

        assertThat(findings.errors()).isEmpty();
        assertThat(findings.warnings()).hasSize(3)
                .anySatisfy(warning -> assertThat(warning).startsWith("POS_ENABLED"))
                .anySatisfy(warning -> assertThat(warning).startsWith("RATE_LIMIT_TRUSTED_PROXIES"))
                .anySatisfy(warning -> assertThat(warning).startsWith("SENTRY_DSN"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0.0.0.0", "::", "200.1.2.3", "api.uvostore.cl"})
    @DisplayName("IMP-05: un backend que escucha fuera de loopback o de la red privada se advierte, sin impedir el arranque")
    void aPublicServerAddressWarns(String address) {
        MockEnvironment properties = production();
        properties.setProperty("server.address", address);

        Findings findings = check(AppEnvironment.STAGING, properties, sentry("staging"), APP_ROLE);

        assertThat(findings.errors()).isEmpty();
        assertThat(findings.warnings()).singleElement().asString().startsWith("SERVER_ADDRESS");
    }

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "localhost", "::1", "10.0.0.5", "192.168.1.10", "172.16.0.2"})
    @DisplayName("IMP-05: loopback y red privada no se advierten")
    void aPrivateServerAddressIsFine(String address) {
        MockEnvironment properties = production();
        properties.setProperty("server.address", address);

        assertThat(check(AppEnvironment.PRODUCTION, properties, sentry("production"), APP_ROLE).warnings()).isEmpty();
    }

    /** Todo lo que pide producción, bien puesto. Cada test le cambia una sola cosa. */
    static MockEnvironment production() {
        return new MockEnvironment()
                .withProperty("app.public-url.storefront", "https://{host}")
                .withProperty("app.public-url.api", "https://{host}")
                .withProperty("app.public-url.platform-domain", "uvostore.cl")
                .withProperty("webpay.enabled", "true")
                .withProperty("stripe.enabled", "false")
                .withProperty("mercadopago.enabled", "true")
                .withProperty("webpay.environment", "production")
                .withProperty("webpay.parent-commerce-code", "597099999999")
                .withProperty("webpay.api-key", "clave-de-produccion-de-transbank")
                .withProperty("app.storage.driver", "local")
                .withProperty("app.upload-dir", UPLOAD_DIR)
                .withProperty("spring.mail.host", "smtp.uvostore.cl")
                .withProperty("app.swagger.enabled", "false")
                .withProperty("app.encryption-key", "dGVzdC1vbmx5LWtleS1ub3QtYS1yZWFsLW9uZS0zMmI=")
                .withProperty("spring.datasource.username", "uvostore_app")
                .withProperty("app.flyway.user", "uvostore_migrador")
                .withProperty("app.pos.enabled", "true")
                .withProperty("app.pos.entitlement.public-keys", "alfoz-2026=MCowBQYDK2VwAyEApyqaf9ITx8pnQJzwJcro0jXRpiN/d0kfTp9JwmhUA/8=")
                .withProperty("app.rate-limit.trusted-proxies", "10.0.0.0/8")
                .withProperty("server.address", "127.0.0.1")
                .withProperty("app.metrics.token", METRICS_TOKEN);
    }

    private static final String METRICS_TOKEN = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    /** El application.properties que se despacha, sin ninguna variable de entorno: lo que arranca sin configurar. */
    static MockEnvironment shippedDefaults() throws IOException {
        MockEnvironment environment = new MockEnvironment();
        environment.getPropertySources().addLast(new ResourcePropertySource("classpath:application.properties"));
        return environment;
    }

    static UnaryOperator<String> sentry(String environment) {
        Map<String, String> env = new LinkedHashMap<>();
        env.put(SentryBootstrap.ENV_DSN, SENTRY_DSN);
        env.put(SentryBootstrap.ENV_ENVIRONMENT, environment);
        env.put(SentryBootstrap.ENV_RELEASE, "v1.0.0");
        return env::get;
    }

    private static Findings check(AppEnvironment environment, MockEnvironment properties,
                                  UnaryOperator<String> processEnv, DatabaseRole role) {
        return ProductionConfigurationRules.check(environment, properties, processEnv, () -> role);
    }

    private static Arguments row(String envVar, String key, String value) {
        return Arguments.of(envVar, Map.of(key, value));
    }
}
