package org.uvo.uvostore.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.uvo.uvostore.service.catalog.S3FileStorageServiceImpl;
import org.uvo.uvostore.service.catalog.S3StorageProperties;
import org.uvo.uvostore.service.catalog.UploadedImageValidator;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

import java.net.URI;

/**
 * STORAGE-01. Arma el almacenamiento de imágenes en S3 cuando {@code APP_STORAGE_DRIVER=s3}.
 *
 * <p>Con el driver local (el valor por defecto) nada de esto existe: ni el cliente, ni el enlace de
 * {@link S3StorageProperties}, que exige un bucket. Así desarrollo y la suite siguen sin necesitar AWS.
 *
 * <p>El cliente es un bean para que Spring lo cierre al apagar (libera el pool de conexiones HTTP) y para que haya
 * un solo sitio donde se deciden credenciales y tiempos. Los tiempos importan: sin ellos el SDK no pone tope a una
 * llamada, y una subida colgada retiene el hilo de Tomcat y la conexión de base de datos de la transacción que la
 * envuelve. Los reintentos son los del modo estándar del SDK (3 intentos con backoff), dentro del tope total.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "app.storage", name = "driver", havingValue = "s3")
@EnableConfigurationProperties(S3StorageProperties.class)
public class S3StorageConfiguration {

    private static final Logger log = LoggerFactory.getLogger(S3StorageConfiguration.class);

    @Bean(destroyMethod = "close")
    public S3Client storageS3Client(S3StorageProperties properties) {
        S3ClientBuilder builder = S3Client.builder()
                .region(Region.of(properties.region()))
                .credentialsProvider(credentials(properties))
                .overrideConfiguration(ClientOverrideConfiguration.builder()
                        .apiCallTimeout(properties.apiCallTimeout())
                        .apiCallAttemptTimeout(properties.apiCallAttemptTimeout())
                        .build());
        if (properties.endpoint() != null) {
            builder.endpointOverride(URI.create(properties.endpoint())).forcePathStyle(true);
        }
        // toString() no lleva el secreto ni el access key completo.
        log.info("Imágenes en S3: {}", properties);
        return builder.build();
    }

    @Bean
    public S3FileStorageServiceImpl s3FileStorageService(S3Client storageS3Client, S3StorageProperties properties,
                                                         UploadedImageValidator imageValidator) {
        return new S3FileStorageServiceImpl(storageS3Client, properties, imageValidator);
    }

    private static AwsCredentialsProvider credentials(S3StorageProperties properties) {
        if (properties.hasStaticCredentials()) {
            return StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(properties.accessKey(), properties.secretKey()));
        }
        // Sin claves en la configuración: variables AWS_*, perfil ~/.aws o el rol de la instancia, en ese orden.
        return DefaultCredentialsProvider.builder().build();
    }
}
