package org.uvo.uvostore.service.catalog;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * STORAGE-01. La configuración de {@code app.storage.driver=s3}, validada al arrancar.
 *
 * <p>Antes cada valor llegaba suelto por {@code @Value} y sin revisar: un bucket vacío o una sola de las dos claves
 * arrancaba bien y fallaba con la primera imagen que subía un comerciante, en producción, con un error del SDK. Ahora
 * el contexto no arranca, en cualquier ambiente, y el mensaje dice qué variable corregir.
 * {@code ProductionConfigurationRules} sigue revisando lo que depende del ambiente (https en staging y producción).
 *
 * <p>Solo se enlaza con el driver de S3 (lo registra {@code S3StorageConfiguration}): con el driver local estas
 * propiedades no se leen y pueden quedar vacías.
 *
 * @param bucket                 el bucket del ambiente. Obligatorio.
 * @param region                 región del bucket ({@code sa-east-1} para Chile). Por defecto {@code us-east-1}.
 * @param accessKey              clave del usuario IAM del ambiente. Vacía junto con {@code secretKey}: se usa la
 *                               cadena por defecto del SDK (variables {@code AWS_*}, perfil, rol de la instancia).
 * @param secretKey              su secreto. Nunca sale en {@link #toString()}.
 * @param endpoint               solo para proveedores compatibles con S3 (MinIO, R2, S3Mock). Activa path-style.
 * @param publicBaseUrl          CDN o dominio propio delante del bucket. Si está, las URL públicas salen de aquí.
 * @param cacheControl           cabecera {@code Cache-Control} de cada objeto. Las claves son UUID y nunca se
 *                               sobrescriben, así que por defecto el objeto es inmutable por un año.
 * @param apiCallTimeout         tope de una operación completa, reintentos incluidos.
 * @param apiCallAttemptTimeout  tope de cada intento.
 * @param keyPrefix              carpeta del bucket donde vive todo lo de este proyecto (por ejemplo {@code ec}). Se
 *                               normaliza a {@code ec/}; en blanco, las claves van en la raíz del bucket. Es parte de
 *                               la clave que se guarda en la base, así que cambiarlo después no rompe las imágenes
 *                               que ya existen: siguen apuntando a donde se subieron.
 */
@ConfigurationProperties(prefix = "app.storage.s3")
public record S3StorageProperties(
        String bucket,
        String region,
        String accessKey,
        String secretKey,
        String endpoint,
        String publicBaseUrl,
        String cacheControl,
        Duration apiCallTimeout,
        Duration apiCallAttemptTimeout,
        String keyPrefix) {

    public static final String DEFAULT_REGION = "us-east-1";
    public static final String DEFAULT_CACHE_CONTROL = "public, max-age=31536000, immutable";
    public static final Duration DEFAULT_API_CALL_TIMEOUT = Duration.ofSeconds(30);
    public static final Duration DEFAULT_API_CALL_ATTEMPT_TIMEOUT = Duration.ofSeconds(10);

    // Reglas de nombre de bucket de S3: 3 a 63 caracteres, minúsculas, dígitos, puntos y guiones, empieza y termina
    // en letra o dígito. Los ".." se rechazan aparte.
    private static final Pattern BUCKET_NAME = Pattern.compile("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]");
    // Laxa a propósito: AWS (sa-east-1), pero también proveedores compatibles con nombres propios (R2 usa "auto").
    // Segmentos de carpeta seguros para una clave de S3 y para una URL sin escapar: letras, dígitos, punto, guion y
    // guion bajo, separados por "/". Los segmentos "." y ".." se rechazan aparte.
    private static final Pattern KEY_PREFIX = Pattern.compile("[A-Za-z0-9._-]+(/[A-Za-z0-9._-]+)*");
    private static final Pattern REGION_NAME = Pattern.compile("[a-z0-9][a-z0-9-]*");

    public S3StorageProperties {
        bucket = trimToNull(bucket);
        if (bucket == null) {
            throw new IllegalStateException("APP_STORAGE_S3_BUCKET está vacío con APP_STORAGE_DRIVER=s3: no hay dónde "
                    + "guardar las imágenes. Pon el bucket del ambiente.");
        }
        if (!BUCKET_NAME.matcher(bucket).matches() || bucket.contains("..")) {
            throw new IllegalStateException("APP_STORAGE_S3_BUCKET es '" + bucket + "', que no es un nombre de bucket "
                    + "válido: de 3 a 63 caracteres, en minúsculas, con dígitos, puntos o guiones.");
        }

        region = trimToNull(region);
        region = region == null ? DEFAULT_REGION : region.toLowerCase(Locale.ROOT);
        if (!REGION_NAME.matcher(region).matches()) {
            throw new IllegalStateException("APP_STORAGE_S3_REGION es '" + region + "', que no es una región válida "
                    + "(por ejemplo sa-east-1).");
        }

        accessKey = trimToNull(accessKey);
        secretKey = trimToNull(secretKey);
        if ((accessKey == null) != (secretKey == null)) {
            throw new IllegalStateException("APP_STORAGE_S3_ACCESS_KEY y APP_STORAGE_S3_SECRET_KEY van juntas: pon las "
                    + "dos, o deja las dos vacías para usar la cadena de credenciales por defecto de AWS.");
        }

        endpoint = absoluteHttpUrl(endpoint, "APP_STORAGE_S3_ENDPOINT");
        publicBaseUrl = absoluteHttpUrl(publicBaseUrl, "APP_STORAGE_S3_PUBLIC_BASE_URL");

        cacheControl = trimToNull(cacheControl);
        if (cacheControl == null) {
            cacheControl = DEFAULT_CACHE_CONTROL;
        }

        apiCallTimeout = positiveOrDefault(apiCallTimeout, DEFAULT_API_CALL_TIMEOUT, "APP_STORAGE_S3_API_CALL_TIMEOUT");
        apiCallAttemptTimeout = positiveOrDefault(apiCallAttemptTimeout, DEFAULT_API_CALL_ATTEMPT_TIMEOUT,
                "APP_STORAGE_S3_API_CALL_ATTEMPT_TIMEOUT");
        keyPrefix = normalizeKeyPrefix(keyPrefix);

        if (apiCallAttemptTimeout.compareTo(apiCallTimeout) > 0) {
            throw new IllegalStateException("APP_STORAGE_S3_API_CALL_ATTEMPT_TIMEOUT (" + apiCallAttemptTimeout
                    + ") es mayor que APP_STORAGE_S3_API_CALL_TIMEOUT (" + apiCallTimeout + "): no quedaría tiempo "
                    + "para ningún reintento.");
        }
    }

    /** La clave completa de un objeto: el prefijo del proyecto, si hay, delante de la clave relativa. */
    public String objectKey(String relativeKey) {
        return keyPrefix == null ? relativeKey : keyPrefix + relativeKey;
    }

    public boolean hasStaticCredentials() {
        return accessKey != null;
    }

    /** Sin secretos: este objeto puede acabar en un log o en el mensaje de un error de arranque. */
    @Override
    public String toString() {
        return "S3StorageProperties[bucket=" + bucket + ", region=" + region
                + ", credentials=" + (hasStaticCredentials() ? "static(" + maskedAccessKey() + ")" : "default-chain")
                + ", endpoint=" + endpoint + ", publicBaseUrl=" + publicBaseUrl + ", cacheControl=" + cacheControl
                + ", apiCallTimeout=" + apiCallTimeout + ", apiCallAttemptTimeout=" + apiCallAttemptTimeout
                + ", keyPrefix=" + keyPrefix + "]";
    }

    /** Los últimos cuatro caracteres del access key, lo justo para saber qué usuario IAM está en uso. */
    public String maskedAccessKey() {
        if (accessKey == null) {
            return null;
        }
        return accessKey.length() <= 4 ? "****" : "****" + accessKey.substring(accessKey.length() - 4);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String absoluteHttpUrl(String value, String envVar) {
        String trimmed = trimToNull(value);
        if (trimmed == null) {
            return null;
        }
        try {
            URI uri = new URI(trimmed);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!(scheme.equals("http") || scheme.equals("https")) || uri.getHost() == null
                    || uri.getQuery() != null || uri.getFragment() != null) {
                throw new IllegalStateException(envVar + " es '" + trimmed + "': tiene que ser una URL absoluta http(s), "
                        + "sin query ni fragmento.");
            }
        } catch (URISyntaxException e) {
            throw new IllegalStateException(envVar + " es '" + trimmed + "', que no es una URL válida.", e);
        }
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    private static String normalizeKeyPrefix(String value) {
        String trimmed = trimToNull(value);
        if (trimmed == null) {
            return null;
        }
        String stripped = trimmed.replaceAll("^/+", "").replaceAll("/+$", "");
        if (stripped.isEmpty()) {
            return null;
        }
        boolean dotSegment = false;
        for (String segment : stripped.split("/")) {
            dotSegment |= segment.equals(".") || segment.equals("..");
        }
        if (!KEY_PREFIX.matcher(stripped).matches() || dotSegment) {
            throw new IllegalStateException("APP_STORAGE_S3_KEY_PREFIX es '" + trimmed + "': tiene que ser una carpeta "
                    + "(letras, dígitos, punto, guion o guion bajo, separados por /), sin '.' ni '..'.");
        }
        return stripped + "/";
    }

    private static Duration positiveOrDefault(Duration value, Duration fallback, String envVar) {
        if (value == null) {
            return fallback;
        }
        if (value.isNegative() || value.isZero()) {
            throw new IllegalStateException(envVar + " es " + value + ": tiene que ser mayor que cero.");
        }
        return value;
    }
}
