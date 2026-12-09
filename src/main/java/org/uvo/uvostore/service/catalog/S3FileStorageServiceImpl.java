package org.uvo.uvostore.service.catalog;

import org.springframework.web.multipart.MultipartFile;
import org.uvo.uvostore.security.TenantContext;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.UUID;

// Fase 4: cloud storage for merchant-uploaded images, on top of the AWS SDK v2 S3 client — which,
// via endpointOverride, also talks to any S3-compatible provider (MinIO, DigitalOcean Spaces,
// Cloudflare R2, S3Mock in the CI rehearsal), not only real AWS S3. One bucket per environment for
// the whole platform, same "platform-level infra + per-store data" split already used for Webpay
// (parent commerce code) and MercadoPago — keys are prefixed with the store id
// (`[{keyPrefix}/]{directory}/{storeId}/{uuid}.ext`, STORAGE-02) so nothing further is needed to keep tenants' files apart
// within the single bucket, and the closed-store purge can list a store's objects by prefix.
//
// This client deliberately does NOT set an object ACL on upload: AWS disabled ACLs by default for
// buckets created since April 2023 ("Bucket owner enforced"), so a PutObject call carrying
// `public-read` would fail outright on a modern bucket. Instead, the operator configures public
// read access via a bucket policy (ops/s3/politica-lectura-publica.json), or leaves the bucket
// private and puts a CDN with its own access control in front of it (app.storage.s3.public-base-url).
//
// STORAGE-01:
// - The S3Client is a Spring bean built by S3StorageConfiguration (timeouts, credentials, closed on
//   shutdown) and the configuration is a validated S3StorageProperties, instead of seven loose
//   @Value strings and a client nobody closed. That also makes store()/delete() testable with a
//   mocked client (storage/S3FileStorageServiceTest) — before, only publicUrl() had tests.
// - Every object carries Cache-Control (immutable by default: keys are UUIDs and never overwritten),
//   so browsers and any CDN stop re-requesting the same product photo on every page view.
// - The upload stream is closed; it used to be handed to the SDK and left open.
// - Upload and delete follow the surrounding transaction (StorageTransactions): a rolled-back upload
//   is removed, and a delete waits for the commit of the row that pointed at the object.
// - A direct upload/delete failure still propagates as an unchecked exception — a broken upload
//   must fail the request, not silently succeed with a missing image.
public class S3FileStorageServiceImpl implements FileStorageService {

    private final S3Client s3Client;
    private final S3StorageProperties properties;
    private final UploadedImageValidator imageValidator;

    public S3FileStorageServiceImpl(S3Client s3Client, S3StorageProperties properties,
                                    UploadedImageValidator imageValidator) {
        this.s3Client = Objects.requireNonNull(s3Client, "s3Client");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.imageValidator = Objects.requireNonNull(imageValidator, "imageValidator");
    }

    @Override
    public String store(MultipartFile file, String directory) {
        Long storeId = TenantContext.requireStoreId();
        // A8: same rule as the local driver — extension AND the content type stored on the object
        // both come from the detected type, not from anything the client supplied. Getting the
        // content type right matters more here: S3 serves it back verbatim to every viewer.
        UploadedImageValidator.ImageKind kind = imageValidator.validate(file);
        // STORAGE-02: el prefijo del proyecto (APP_STORAGE_S3_KEY_PREFIX, "ec/") va DENTRO de la clave que se guarda
        // en la base. Así publicUrl() y delete() no tienen que recordarlo, y cambiarlo después no rompe lo ya subido.
        String key = properties.objectKey(directory + "/" + storeId + "/" + UUID.randomUUID() + kind.extension());

        PutObjectRequest request = PutObjectRequest.builder()
                .bucket(properties.bucket())
                .key(key)
                .contentType(kind.contentType())
                .cacheControl(properties.cacheControl())
                .build();
        try (InputStream content = file.getInputStream()) {
            s3Client.putObject(request, RequestBody.fromInputStream(content, file.getSize()));
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read uploaded file for S3 upload", e);
        }

        StorageTransactions.discardOnRollback(key, this::deleteNow);
        return key;
    }

    @Override
    public void delete(String path) {
        StorageTransactions.deleteAfterCommit(path, this::deleteNow);
    }

    private void deleteNow(String key) {
        s3Client.deleteObject(DeleteObjectRequest.builder().bucket(properties.bucket()).key(key).build());
    }

    @Override
    public String publicUrl(String path) {
        if (path == null) return null;
        if (properties.publicBaseUrl() != null) {
            return properties.publicBaseUrl() + "/" + path;
        }
        if (properties.endpoint() != null) {
            // Path-style, the common convention for MinIO/self-hosted S3-compatible endpoints.
            return properties.endpoint() + "/" + properties.bucket() + "/" + path;
        }
        if (properties.bucket().contains(".")) {
            // A dotted bucket name breaks the *.s3.<region>.amazonaws.com wildcard certificate under
            // virtual-hosted style, so the browser would refuse the image over https. Path-style works.
            return "https://s3." + properties.region() + ".amazonaws.com/" + properties.bucket() + "/" + path;
        }
        return "https://" + properties.bucket() + ".s3." + properties.region() + ".amazonaws.com/" + path;
    }
}
