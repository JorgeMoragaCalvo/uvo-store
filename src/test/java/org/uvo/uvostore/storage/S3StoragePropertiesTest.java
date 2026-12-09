package org.uvo.uvostore.storage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.uvo.uvostore.service.catalog.S3StorageProperties;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * STORAGE-01. La configuración de S3 se valida al arrancar, en cualquier ambiente: antes un bucket vacío o una sola
 * de las dos claves arrancaba bien y fallaba con la primera imagen que subía un comerciante.
 */
class S3StoragePropertiesTest {

    @Test
    @DisplayName("Lo mínimo es el bucket; el resto toma sus valores por defecto")
    void defaultsFillEverythingButTheBucket() {
        S3StorageProperties properties = props("uvostore-production", null, null, null, null, null);

        assertThat(properties.region()).isEqualTo(S3StorageProperties.DEFAULT_REGION);
        assertThat(properties.hasStaticCredentials()).isFalse();
        assertThat(properties.endpoint()).isNull();
        assertThat(properties.publicBaseUrl()).isNull();
        assertThat(properties.cacheControl()).isEqualTo(S3StorageProperties.DEFAULT_CACHE_CONTROL);
        assertThat(properties.apiCallTimeout()).isEqualTo(S3StorageProperties.DEFAULT_API_CALL_TIMEOUT);
        assertThat(properties.apiCallAttemptTimeout()).isEqualTo(S3StorageProperties.DEFAULT_API_CALL_ATTEMPT_TIMEOUT);
    }

    @Test
    @DisplayName("Los valores en blanco cuentan como ausentes y las URL pierden la barra final")
    void blanksAreAbsentAndUrlsAreNormalized() {
        S3StorageProperties properties = props(" uvostore-staging ", " SA-EAST-1 ", "  ", "  ",
                "https://minio.interno:9000/", "https://imagenes.tienda.cl/");

        assertThat(properties.bucket()).isEqualTo("uvostore-staging");
        assertThat(properties.region()).isEqualTo("sa-east-1");
        assertThat(properties.hasStaticCredentials()).isFalse();
        assertThat(properties.endpoint()).isEqualTo("https://minio.interno:9000");
        assertThat(properties.publicBaseUrl()).isEqualTo("https://imagenes.tienda.cl");
    }

    @Test
    @DisplayName("Sin bucket, o con un nombre inválido, no arranca y dice qué variable corregir")
    void bucketIsRequiredAndValidated() {
        assertThatThrownBy(() -> props("  ", null, null, null, null, null))
                .hasMessageContaining("APP_STORAGE_S3_BUCKET");
        assertThatThrownBy(() -> props("Mi_Bucket", null, null, null, null, null))
                .hasMessageContaining("APP_STORAGE_S3_BUCKET");
        assertThatThrownBy(() -> props("a..b", null, null, null, null, null))
                .hasMessageContaining("APP_STORAGE_S3_BUCKET");
    }

    @Test
    @DisplayName("Access key y secret van juntas")
    void credentialsComeInPairs() {
        assertThatThrownBy(() -> props("uvostore-production", null, "AKIAEXAMPLE", null, null, null))
                .hasMessageContaining("APP_STORAGE_S3_SECRET_KEY");
        assertThatThrownBy(() -> props("uvostore-production", null, null, "secreto", null, null))
                .hasMessageContaining("APP_STORAGE_S3_ACCESS_KEY");
        assertThat(props("uvostore-production", null, "AKIAEXAMPLE", "secreto", null, null).hasStaticCredentials())
                .isTrue();
    }

    @Test
    @DisplayName("Endpoint y URL pública tienen que ser URL absolutas http(s)")
    void urlsMustBeAbsoluteHttp() {
        assertThatThrownBy(() -> props("uvostore-production", null, null, null, "minio:9000", null))
                .hasMessageContaining("APP_STORAGE_S3_ENDPOINT");
        assertThatThrownBy(() -> props("uvostore-production", null, null, null, null, "ftp://cdn.tienda.cl"))
                .hasMessageContaining("APP_STORAGE_S3_PUBLIC_BASE_URL");
        assertThatThrownBy(() -> props("uvostore-production", null, null, null, null, "https://cdn.tienda.cl/?v=1"))
                .hasMessageContaining("APP_STORAGE_S3_PUBLIC_BASE_URL");
    }

    @Test
    @DisplayName("Los tiempos tienen que ser positivos, y el de cada intento no mayor que el total")
    void timeoutsAreValidated() {
        assertThatThrownBy(() -> new S3StorageProperties("uvostore-production", null, null, null, null, null, null,
                Duration.ZERO, null, null)).hasMessageContaining("APP_STORAGE_S3_API_CALL_TIMEOUT");
        assertThatThrownBy(() -> new S3StorageProperties("uvostore-production", null, null, null, null, null, null,
                Duration.ofSeconds(5), Duration.ofSeconds(10), null)).hasMessageContaining("APP_STORAGE_S3_API_CALL_ATTEMPT_TIMEOUT");
    }

    @Test
    @DisplayName("STORAGE-02: el prefijo se normaliza a una carpeta, y en blanco no hay prefijo")
    void keyPrefixIsNormalizedToAFolder() {
        assertThat(withPrefix("ec").objectKey("products/1/a.png")).isEqualTo("ec/products/1/a.png");
        assertThat(withPrefix(" /ec/ ").keyPrefix()).isEqualTo("ec/");
        assertThat(withPrefix("uvo/ec").keyPrefix()).isEqualTo("uvo/ec/");
        assertThat(withPrefix("  ").objectKey("products/1/a.png")).isEqualTo("products/1/a.png");
        assertThat(withPrefix(null).keyPrefix()).isNull();
    }

    @Test
    @DisplayName("STORAGE-02: un prefijo con '..', espacios o caracteres raros no arranca")
    void keyPrefixRejectsUnsafeValues() {
        assertThatThrownBy(() -> withPrefix("../otro")).hasMessageContaining("APP_STORAGE_S3_KEY_PREFIX");
        assertThatThrownBy(() -> withPrefix("ec/../finanzas")).hasMessageContaining("APP_STORAGE_S3_KEY_PREFIX");
        assertThatThrownBy(() -> withPrefix("mi carpeta")).hasMessageContaining("APP_STORAGE_S3_KEY_PREFIX");
        assertThatThrownBy(() -> withPrefix("ec//img")).hasMessageContaining("APP_STORAGE_S3_KEY_PREFIX");
    }

    private static S3StorageProperties withPrefix(String keyPrefix) {
        return new S3StorageProperties("uvostore-production", null, null, null, null, null, null, null, null,
                keyPrefix);
    }

    @Test
    @DisplayName("toString no lleva el secreto ni el access key completo: puede acabar en un log")
    void toStringNeverCarriesSecrets() {
        String text = props("uvostore-production", null, "AKIAIOSFODNN7EXAMPLE", "wJalrXUtnFEMI/K7MDENG", null, null)
                .toString();

        assertThat(text).doesNotContain("wJalrXUtnFEMI").doesNotContain("AKIAIOSFODNN7EXAMPLE").contains("****MPLE");
    }

    private static S3StorageProperties props(String bucket, String region, String accessKey, String secretKey,
                                             String endpoint, String publicBaseUrl) {
        return new S3StorageProperties(bucket, region, accessKey, secretKey, endpoint, publicBaseUrl, null, null, null,
                null);
    }
}
