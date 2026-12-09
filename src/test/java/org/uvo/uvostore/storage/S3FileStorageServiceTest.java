package org.uvo.uvostore.storage;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.security.TenantContext;
import org.uvo.uvostore.service.BusinessException;
import org.uvo.uvostore.service.catalog.S3FileStorageServiceImpl;
import org.uvo.uvostore.service.catalog.S3StorageProperties;
import org.uvo.uvostore.service.catalog.UploadedImageValidator;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * STORAGE-01. Lo que el driver de S3 le pide al bucket, con un {@link S3Client} simulado: antes solo
 * {@code publicUrl()} tenía tests, porque el cliente se armaba dentro del constructor y no había cómo reemplazarlo.
 * Lo que S3 hace de verdad con esas peticiones lo prueba el ensayo de CI contra S3Mock (ops/servidor/ensayo).
 */
class S3FileStorageServiceTest {

    private static final Store STORE = Store.builder().id(42L).name("Tienda").slug("tienda").build();

    private final S3Client client = mock(S3Client.class);
    private final S3FileStorageServiceImpl storage = new S3FileStorageServiceImpl(client,
            new S3StorageProperties("uvostore-imagenes", "sa-east-1", "AKIAEXAMPLE1234", "secreto", null, null,
                    null, null, null, "ec"),
            new UploadedImageValidator());

    @AfterEach
    void clean() {
        TenantContext.clear();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("La subida va al bucket del ambiente, bajo la tienda, con el tipo detectado y Cache-Control inmutable")
    void uploadWritesTheObjectWithDetectedTypeAndCacheHeaders() {
        byte[] png = png();
        // El cliente declara otro nombre y otro tipo: ninguno de los dos se usa (A8).
        MockMultipartFile file = new MockMultipartFile("image", "foto.html", "text/html", png);

        String key = withinStore(() -> storage.store(file, "products"));

        // STORAGE-02: todo bajo la carpeta del proyecto en el bucket compartido.
        assertThat(key).matches("ec/products/42/[0-9a-f-]{36}\\.png");
        ArgumentCaptor<PutObjectRequest> request = ArgumentCaptor.forClass(PutObjectRequest.class);
        ArgumentCaptor<RequestBody> body = ArgumentCaptor.forClass(RequestBody.class);
        verify(client).putObject(request.capture(), body.capture());
        assertThat(request.getValue().bucket()).isEqualTo("uvostore-imagenes");
        assertThat(request.getValue().key()).isEqualTo(key);
        assertThat(request.getValue().contentType()).isEqualTo("image/png");
        assertThat(request.getValue().cacheControl()).isEqualTo(S3StorageProperties.DEFAULT_CACHE_CONTROL);
        assertThat(request.getValue().acl()).as("sin ACL: los buckets nuevos las rechazan").isNull();
        assertThat(body.getValue().optionalContentLength()).contains((long) png.length);
    }

    @Test
    @DisplayName("Un archivo que no es imagen no llega a S3")
    void invalidFileNeverReachesTheBucket() {
        MockMultipartFile file = new MockMultipartFile("image", "foto.png", "image/png", "<svg onload=x>".getBytes());

        assertThatThrownBy(() -> withinStore(() -> storage.store(file, "products")))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(client);
    }

    @Test
    @DisplayName("Sin tienda no se sube nada: la clave no tendría a quién pertenecer")
    void uploadWithoutAStoreFails() {
        MockMultipartFile file = new MockMultipartFile("image", "foto.png", "image/png", png());

        assertThatThrownBy(() -> storage.store(file, "products")).isInstanceOf(BusinessException.class);
        verifyNoInteractions(client);
    }

    @Test
    @DisplayName("Si la transacción se revierte, el objeto subido se borra del bucket")
    void rolledBackUploadIsRemovedFromTheBucket() {
        TransactionSynchronizationManager.initSynchronization();
        String key = withinStore(() -> storage.store(new MockMultipartFile("image", "a.png", "image/png", png()),
                "banners"));

        TransactionSynchronizationUtils.invokeAfterCompletion(
                TransactionSynchronizationManager.getSynchronizations(), TransactionSynchronization.STATUS_ROLLED_BACK);

        ArgumentCaptor<DeleteObjectRequest> delete = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(client).deleteObject(delete.capture());
        assertThat(delete.getValue().bucket()).isEqualTo("uvostore-imagenes");
        assertThat(delete.getValue().key()).isEqualTo(key);
    }

    @Test
    @DisplayName("Borrar dentro de una transacción espera al commit")
    void deleteInsideATransactionWaitsForTheCommit() {
        TransactionSynchronizationManager.initSynchronization();

        storage.delete("ec/products/42/a.png");
        verify(client, never()).deleteObject(any(DeleteObjectRequest.class));

        TransactionSynchronizationUtils.invokeAfterCommit(TransactionSynchronizationManager.getSynchronizations());
        ArgumentCaptor<DeleteObjectRequest> delete = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(client).deleteObject(delete.capture());
        assertThat(delete.getValue().key()).as("la clave guardada ya trae el prefijo: no se agrega otra vez")
                .isEqualTo("ec/products/42/a.png");
    }

    @Test
    @DisplayName("Sin transacción, borrar es inmediato; una ruta vacía no llama a S3")
    void deleteWithoutATransactionIsImmediate() {
        storage.delete(null);
        storage.delete("");
        verifyNoInteractions(client);

        storage.delete("products/42/a.png");
        verify(client).deleteObject(any(DeleteObjectRequest.class));
    }

    private static <T> T withinStore(java.util.function.Supplier<T> action) {
        Object[] result = new Object[1];
        TenantContext.runWithin(STORE, () -> result[0] = action.get());
        @SuppressWarnings("unchecked")
        T value = (T) result[0];
        return value;
    }

    private static byte[] png() {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
