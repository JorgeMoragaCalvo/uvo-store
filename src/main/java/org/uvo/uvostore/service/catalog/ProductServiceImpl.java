package org.uvo.uvostore.service.catalog;

import org.uvo.uvostore.service.pos.PosCatalogCommandService;

import jakarta.transaction.Transactional;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.uvo.uvostore.entity.audit.enums.AuditAction;
import org.uvo.uvostore.entity.audit.enums.AuditTargetType;
import org.uvo.uvostore.entity.catalog.Brand;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.ProductImage;
import org.uvo.uvostore.entity.catalog.ProductVariation;
import org.uvo.uvostore.entity.catalog.enums.ProductType;
import org.uvo.uvostore.repository.BrandRepository;
import org.uvo.uvostore.repository.CategoryRepository;
import org.uvo.uvostore.repository.OrderItemRepository;
import org.uvo.uvostore.repository.ProductRepository;
import org.uvo.uvostore.repository.ProductSyncMappingRepository;
import org.uvo.uvostore.security.TenantContext;
import org.uvo.uvostore.service.BusinessException;
import org.uvo.uvostore.service.audit.AuditDiff;
import org.uvo.uvostore.service.audit.AuditEntry;
import org.uvo.uvostore.service.audit.AuditTrail;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@Service
public class ProductServiceImpl implements ProductService {

    private final ProductRepository productRepository;
    private final CategoryRepository categoryRepository;
    private final ProductImageService productImageService;
    private final PosCatalogOwnership posOwnership;
    private final AuditTrail auditTrail;
    private final OrderItemRepository orderItemRepository;
    private final ProductSyncMappingRepository mappingRepository;
    private final FileStorageService fileStorageService;
    private final ProductSlugs productSlugs;
    private final SkuGuard skuGuard;
    private final BrandRepository brandRepository;
    private final PosCatalogCommandService posCatalogCommands;

    public ProductServiceImpl(
            ProductRepository productRepository,
            CategoryRepository categoryRepository,
            ProductImageService productImageService,
            PosCatalogOwnership posOwnership,
            AuditTrail auditTrail,
            OrderItemRepository orderItemRepository,
            ProductSyncMappingRepository mappingRepository,
            FileStorageService fileStorageService,
            ProductSlugs productSlugs,
            SkuGuard skuGuard,
            BrandRepository brandRepository,
            PosCatalogCommandService posCatalogCommands) {
        this.productRepository = productRepository;
        this.categoryRepository = categoryRepository;
        this.productImageService = productImageService;
        this.posOwnership = posOwnership;
        this.auditTrail = auditTrail;
        this.orderItemRepository = orderItemRepository;
        this.mappingRepository = mappingRepository;
        this.fileStorageService = fileStorageService;
        this.productSlugs = productSlugs;
        this.skuGuard = skuGuard;
        this.brandRepository = brandRepository;
        this.posCatalogCommands = posCatalogCommands;
    }

    @Override
    @Transactional
    public Product createSimpleProduct(ProductCreateCommand command) {
        checkSale(command, ProductType.SIMPLE, command.price());
        checkWeight(command.weight());
        requireFreeSku(command.sku(), null);
        Product product = new Product();
        product.setStore(TenantContext.requireCurrent());
        // Un producto nuevo no tiene mapeo: nada es del POS todavía.
        applyCommonFields(product, command, EnumSet.noneOf(PosOwnedField.class));
        product.setProductType(ProductType.SIMPLE);
        product.setSku(command.sku());
        product.setPrice(command.price());
        product.setStock(command.stock() != null ? command.stock() : 0);
        product.setManageStock(command.manageStock() == null || command.manageStock());
        product.setWeight(command.weight());
        product.setDiscountPercentage(discountPercentage(product.getPrice(), product.getSalePrice()));
        Product saved = productRepository.save(product);
        persistImages(saved, command.featuredImage(), command.images());
        return saved;
    }

    @Override
    @Transactional
    public Product createVariableProduct(ProductCreateCommand command, List<VariationCommand> variations) {
        checkSale(command, ProductType.VARIABLE, BigDecimal.ZERO);
        Product product = new Product();
        product.setStore(TenantContext.requireCurrent());
        applyCommonFields(product, command, EnumSet.noneOf(PosOwnedField.class));
        // ProductCreate.php::save() (lines 172-176) — variable products get a synthetic
        // "VAR-XXXXXXXX" SKU and price=0/stock=0/manageStock=false.
        product.setProductType(ProductType.VARIABLE);
        product.setSku("VAR-" + randomSkuSuffix());
        product.setPrice(BigDecimal.ZERO);
        product.setStock(0);
        product.setManageStock(false);
        product.setDiscountPercentage(null);
        Product saved = productRepository.save(product);
        persistImages(saved, command.featuredImage(), command.images());
        // NOT wired yet: the `variations` param is accepted by the interface but intentionally
        // unused here. Real Laravel never creates variations in this same call either —
        // ProductCreate.php::save() (lines 209-213) redirects to a SEPARATE variations-management
        // page (ProductVariations.php) after creating just the product shell; variations get
        // added one at a time from there via ProductVariationService (not yet built in this
        // project — no ProductVariationService.java/Impl exists under service/catalog yet).
        // TODO: once ProductVariationService exists, either (a) keep this method shell-only and
        // have callers add variations via ProductVariationService.addVariation() afterward
        // (matches Laravel's actual UX), or (b) loop `variations` here and call
        // ProductVariationService.addVariation(saved.getId(), v) for each — decide based on
        // whether the real REST/SPA flow submits variations in one request or as a follow-up step.
        return saved;
    }

    @Override
    @Transactional
    public Product updateProduct(Long productId, ProductCreateCommand command) {
        Product product = productRepository.findById(productId)
            .filter(p -> p.getStore().getId().equals(TenantContext.requireStoreId()))
            .orElseThrow(() -> new NoSuchElementException("Product " + productId + " not found"));
        if (product.isDiscontinued()) {
            throw new BusinessException("Este producto está descontinuado: restáuralo para editarlo.");
        }
        // POS-2: antes de tocar nada. Si rechazara después, el producto ya estaría cambiado en la sesión (y la
        // consulta de mapeos lo volcaría) y las imágenes de abajo ya estarían en disco.
        // F4 (S3): con una conexión v2 que lo permite y el permiso pos_catalog.manage, el nombre, el SKU y el precio
        // del POS no se rechazan: viajan a UvoPOS como comando y la tienda los escribe cuando el POS confirma.
        Optional<PosCatalogCommandService.Target> commandTarget = posCatalogCommands.target(product);
        Set<PosOwnedField> commandable = commandTarget.isPresent()
                ? posOwnership.commandableFields(product, posOwnership.lockedFields(product))
                : EnumSet.noneOf(PosOwnedField.class);
        Set<PosOwnedField> posOwned = posOwnership.checkUpdate(product, command, commandable);
        // Con el precio en manos del POS, la oferta se compara con el precio guardado: el formulario no lo envía.
        // Si el precio va por comando, con el que se pide.
        checkSale(command, product.getProductType(),
                commandable.contains(PosOwnedField.PRICE) && command.price() != null ? command.price()
                        : posOwned.contains(PosOwnedField.PRICE) ? product.getPrice() : command.price());
        checkWeight(command.weight());
        if (product.getProductType() == ProductType.SIMPLE && !posOwned.contains(PosOwnedField.SKU)) {
            requireFreeSku(command.sku(), product.getId());
        } else if (commandable.contains(PosOwnedField.SKU) && command.sku() != null && !command.sku().isBlank()
                && !command.sku().trim().equals(product.getSku())) {
            requireFreeSku(command.sku().trim(), product.getId());
        }
        // Antes de tocar el producto: con el nombre, el SKU y el precio guardados, que son los que vio el panel.
        if (commandTarget.isPresent() && !commandable.isEmpty()) {
            posCatalogCommands.requestEdit(commandTarget.get(), product, commandable, command.name(), command.sku(),
                    command.price(), command.active());
        }
        Map<String, Object> pricesBefore = priceFields(product);
        applyCommonFields(product, command, posOwned);
        if (product.getProductType() == ProductType.SIMPLE) {
            if (!posOwned.contains(PosOwnedField.SKU)) {
                product.setSku(command.sku());
            }
            if (!posOwned.contains(PosOwnedField.PRICE)) {
                product.setPrice(command.price());
            }
            if (!posOwned.contains(PosOwnedField.STOCK)) {
                product.setStock(command.stock() != null ? command.stock() : 0);
            }
            if (!posOwned.contains(PosOwnedField.MANAGE_STOCK) && command.manageStock() != null) {
                product.setManageStock(command.manageStock());
            }
            // De la tienda, también en un producto del POS: el contrato no lo trae.
            if (command.weight() != null) {
                product.setWeight(command.weight());
            }
        }
        product.setDiscountPercentage(discountPercentage(product.getPrice(), product.getSalePrice()));
        Product saved = productRepository.save(product);
        // PROD-18. Solo el precio: el resto de la ficha no cambia cuánto se cobra. Los cambios que manda el POS
        // (/api/sync, webhooks) no pasan por aquí y no se auditan: ya quedan en sync_webhook_logs.
        AuditDiff prices = AuditDiff.create().values(pricesBefore, priceFields(saved));
        if (prices.hasChanges()) {
            auditTrail.record(AuditEntry.of(AuditAction.PRODUCT_PRICE_UPDATE, AuditTargetType.PRODUCT, saved.getId())
                    .details(prices.with("sku", saved.getSku())));
        }
        // The update path used to drop featuredImage/images on the floor even though ProductRequest
        // accepted them, so the admin panel had no way to add or change a photo after creation —
        // the only fix was deleting the product and making it again. persistImages skips null/empty
        // files, so saving without touching the file inputs still changes nothing. It appends
        // rather than replaces: a new featured image un-features the previous one (see
        // ProductImageServiceImpl.store), and removing one is ProductImageService.removeImage's job.
        persistImages(saved, command.featuredImage(), command.images());
        return saved;
    }

    /**
     * V40. Borra el producto si nadie lo usa; si no, lo descontinúa.
     *
     * <p>Antes se borraba siempre. Con una orden (pagada, pendiente o cancelada) la base lo impedía
     * ({@code order_items} con {@code ON DELETE RESTRICT}) y el panel recibía un 500 sin explicación. Con un vínculo
     * al POS se borraba, el vínculo caía en cascada y la siguiente carga del POS lo volvía a crear. Descontinuado
     * conserva todo eso, deja de verse en la tienda (va inactivo) y en la lista del panel, y se puede restaurar.
     *
     * <p>Al borrarlo de verdad se van también los archivos de sus imágenes, que antes quedaban huérfanos. Mismo
     * orden que {@code ProductImageServiceImpl.removeImage}: el archivo y después la fila.
     */
    @Override
    @Transactional
    public DeletionOutcome deleteProduct(Long productId) {
        Product product = productRepository.findById(productId)
                .filter(p -> p.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Product " + productId + " not found"));
        if (product.isDiscontinued()) {
            return DeletionOutcome.DISCONTINUED;
        }
        if (orderItemRepository.existsByProductId(productId) || mappingRepository.existsByProductId(productId)) {
            // F4. Vinculado a UvoPOS por v2 y con el permiso: la baja se pide también allá.
            posCatalogCommands.requestStatusChange(product, true);
            product.discontinue(Instant.now());
            productRepository.save(product);
            return DeletionOutcome.DISCONTINUED;
        }
        // Un Set: una variación puede usar la misma ruta que una foto de la galería.
        Set<String> files = new LinkedHashSet<>();
        product.getProductImages().stream().map(ProductImage::getImagePath).filter(Objects::nonNull).forEach(files::add);
        product.getVariations().stream().map(ProductVariation::getImage).filter(Objects::nonNull).forEach(files::add);
        files.forEach(fileStorageService::delete);
        productRepository.delete(product);
        return DeletionOutcome.DELETED;
    }

    /**
     * V40. Vuelve a la lista del panel, inactivo: el comerciante lo revisa y lo activa él. No restaura su categoría:
     * si está descontinuada, se pide restaurarla antes, para no dejar un producto vigente dentro de ella.
     */
    @Override
    @Transactional
    public Product restoreProduct(Long productId) {
        Product product = productRepository.findById(productId)
                .filter(p -> p.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Product " + productId + " not found"));
        if (!product.isDiscontinued()) {
            return product;
        }
        Category category = product.getCategory();
        if (category != null && category.isDiscontinued()) {
            throw new BusinessException("La categoría «" + category.getName() + "» está descontinuada: "
                    + "restáurala antes de restaurar este producto.");
        }
        product.restore();
        posCatalogCommands.requestStatusChange(product, false);
        return productRepository.save(product);
    }

    @Override
    @Transactional
    public Product toggleActive(Long productId) {
        Product product = productRepository.findById(productId)
                .filter(p -> p.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Product " + productId + " not found"));
        if (product.isDiscontinued()) {
            throw new BusinessException("Este producto está descontinuado: restáuralo para activarlo.");
        }
        // F6. En la v2 la publicación de un producto vinculado es del POS: el interruptor pide el cambio a UvoPOS y la
        // tienda lo aplica cuando el POS confirma. Sin poder enviar comandos, se rechaza con el mismo mensaje que el
        // formulario. Antes escribía solo aquí, y la conciliación lo revertía sin avisar.
        if (posOwnership.lockedFields(product).contains(PosOwnedField.ACTIVE)) {
            PosCatalogCommandService.Target target = posCatalogCommands.target(product).orElseThrow(() ->
                    new BusinessException("Este producto se sincroniza con UvoPOS: la publicación en la tienda web se "
                            + "cambia en el POS, no en el panel."));
            posCatalogCommands.requestEdit(target, product, EnumSet.of(PosOwnedField.ACTIVE), null, null, null,
                    !product.isActive());
            return product;
        }
        product.setActive(!product.isActive());
        return productRepository.save(product);
    }

    @Override
    @Transactional
    public Product toggleFeatured(Long productId) {
        Product product = productRepository.findById(productId)
                .filter(p -> p.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Product " + productId + " not found"));
        product.setFeatured(!product.isFeatured());
        return productRepository.save(product);
    }

    /**
     * Ofertas desde el panel. Una oferta encendida tiene que poder cobrarse: si no, el producto se vería
     * «en oferta» y se cobraría a precio normal sin que nadie se entere. Se rechaza antes de tocar el
     * producto. Una oferta apagada no se valida: el panel la conserva guardada para volver a encenderla.
     *
     * <p>EffectivePrice sigue tolerando datos incoherentes que lleguen por otra vía (filas viejas, el POS
     * bajando el precio normal por debajo de la oferta): ahí vale el precio normal.
     */
    static void checkSale(ProductCreateCommand command, ProductType type, BigDecimal regularPrice) {
        if (!command.isOnSale()) {
            return;
        }
        if (type == ProductType.VARIABLE) {
            throw new IllegalArgumentException("Un producto con variantes no usa la oferta del producto: "
                    + "la rebaja se define en cada variante con su precio de comparación");
        }
        BigDecimal sale = command.salePrice();
        if (sale == null || sale.signum() <= 0) {
            throw new IllegalArgumentException("El precio de oferta debe ser mayor que 0");
        }
        if (regularPrice == null || sale.compareTo(regularPrice) >= 0) {
            throw new IllegalArgumentException("El precio de oferta debe ser menor que el precio normal");
        }
        if (command.saleStartsAt() != null && command.saleEndsAt() != null
                && !command.saleEndsAt().isAfter(command.saleStartsAt())) {
            throw new IllegalArgumentException("La fecha de término de la oferta debe ser posterior a la de inicio");
        }
    }

    // Etapa 5 por rubro. La misma regla que el peso de una variante (ProductVariationServiceImpl).
    private static void checkWeight(BigDecimal weight) {
        if (weight != null && weight.signum() < 0) {
            throw new BusinessException("El peso del producto no puede ser negativo.");
        }
    }

    // El descuento en % entero, o null cuando no hay rebaja creíble que expresar.
    static Integer discountPercentage(BigDecimal regularPrice, BigDecimal salePrice) {
        if (regularPrice == null || salePrice == null || regularPrice.signum() <= 0 || salePrice.signum() <= 0
                || salePrice.compareTo(regularPrice) >= 0) {
            return null;
        }
        return regularPrice.subtract(salePrice)
                .multiply(BigDecimal.valueOf(100))
                .divide(regularPrice, 0, RoundingMode.HALF_UP)
                .intValue();
    }

    // PROD-18. Lo que decide el precio que se cobra, oferta incluida.
    private static Map<String, Object> priceFields(Product product) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("price", product.getPrice());
        fields.put("salePrice", product.getSalePrice());
        fields.put("discountPercentage", product.getDiscountPercentage());
        fields.put("onSale", product.isOnSale());
        fields.put("saleStartsAt", product.getSaleStartsAt());
        fields.put("saleEndsAt", product.getSaleEndsAt());
        return fields;
    }

    // Ports the base $data array ProductCreate.php::save() builds before the simple/variable
    // branch (lines 143-163) — every field there applies to both product types.
    //
    // POS-2: lo que está en posOwned lo escribe UvoPOS y aquí se deja como está. Con el nombre bloqueado
    // tampoco se recalcula el slug, que el webhook deriva del nombre.
    //
    // V40: el slug solo se calcula al crear o al cambiar el nombre, y libre (ProductSlugs: "-2", "-3"…). Antes era
    // slugify(nombre) en cada guardado, y un nombre repetido —por ejemplo el de un producto descontinuado, que
    // conserva su slug— chocaba con UNIQUE(store_id, slug) como un 500.
    //
    // Etapa 2 por rubro: la marca y las características son de la tienda, también en un producto del POS. Se validan antes
    // de escribir nada: un rechazo deja el producto como estaba.
    private void applyCommonFields(Product product, ProductCreateCommand command, Set<PosOwnedField> posOwned) {
        List<ProductSpecCommand> specs = ProductSpecs.validated(command.specs());
        Brand brand = command.brandId() == null ? null : findBrand(command.brandId());
        if (!posOwned.contains(PosOwnedField.NAME)) {
            boolean renamed = product.getSlug() == null || !Objects.equals(product.getName(), command.name());
            product.setName(command.name());
            if (renamed) {
                product.setSlug(productSlugs.unique(TenantContext.requireStoreId(), command.name(), product.getId()));
            }
        }
        product.setShortDescription(command.shortDescription());
        if (!posOwned.contains(PosOwnedField.DESCRIPTION)) {
            product.setDescription(command.description());
        }
        // POS-2: el formulario no lo envía, así que cada guardado lo borraba. Es identidad del POS.
        if (command.posProductId() != null) {
            product.setPosProductId(command.posProductId());
        }
        // F6. Con la publicación en manos del POS, la tienda la cambia cuando el POS confirma el comando.
        if (!posOwned.contains(PosOwnedField.ACTIVE)) {
            product.setActive(command.active());
        }
        product.setFeatured(command.isFeatured());
        product.setMetaTitle(command.metaTitle());
        product.setMetaDescription(command.metaDescription());
        product.setNew(command.isNew());
        product.setNewUntil(command.newUntil());
        product.setSortOrder(command.sortOrder());
        product.setOnSale(command.isOnSale());
        // Ofertas desde el panel. checkSale ya validó la oferta. discountPercentage no se toma del
        // cliente: lo recalculan los create/update cuando el precio normal ya está fijado, para que no pueda
        // quedar desincronizado del precio de oferta. Es solo informativo: lo que se cobra lo decide
        // EffectivePrice con salePrice.
        product.setSalePrice(command.salePrice());
        product.setSaleStartsAt(command.saleStartsAt());
        product.setSaleEndsAt(command.saleEndsAt());
        if (command.pickupOnly() != null) {
            product.setPickupOnly(command.pickupOnly());
        }
        ProductSpecs.apply(product, specs);
        product.setBrand(brand);

        if (command.categoryId() != null) {
            Category category = categoryRepository.findById(command.categoryId())
                .filter(c -> c.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Category " + command.categoryId() + " not found"));
            if (category.isDiscontinued()) {
                throw new BusinessException("La categoría «" + category.getName() + "» está descontinuada: "
                        + "restáurala o elige otra.");
            }
            product.setCategory(category);
        } else {
            product.setCategory(null);
        }
    }

    private Brand findBrand(Long brandId) {
        return brandRepository.findById(brandId)
                .filter(brand -> brand.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Brand " + brandId + " not found"));
    }

    /**
     * V40. Un SKU repetido como 400 con el producto que lo usa, en vez del 500 de {@code UNIQUE(store_id, sku)}. Pasa
     * más ahora que un producto descontinuado conserva el suyo: en ese caso se sugiere restaurarlo. Desde la Etapa 1 por
     * rubro tampoco puede ser el de una variante ({@link SkuGuard}).
     */
    private void requireFreeSku(String sku, Long selfId) {
        skuGuard.requireFree(TenantContext.requireStoreId(), sku, selfId, null);
    }

    // Str::slug($value) equivalent: lowercase, non-alphanumeric runs collapsed to single hyphens,
    // leading/trailing hyphens trimmed. La unicidad la resuelve ProductSlugs (V40).
    static String slugify(String value) {
        return value.trim().toLowerCase()
            .replaceAll("[^a-z0-9]+", "-")
            .replaceAll("(^-|-$)", "");
    }

    private static String randomSkuSuffix() {
        String chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        SecureRandom random = new SecureRandom();
        StringBuilder sb = new StringBuilder(8);
        for (int i = 0; i < 8; i++) {
            sb.append(chars.charAt(random.nextInt(chars.length())));
        }
        return sb.toString();
    }

    // Ports ProductCreate.php::save()'s image handling (lines 182-206): featured image first
    // (is_featured=true), then gallery images in submitted order (is_featured=false) —
    // ProductImageService.store() computes sort_order/un-featuring internally.
    private void persistImages(Product product, MultipartFile featuredImage, List<MultipartFile> images) {
        if (featuredImage != null && !featuredImage.isEmpty()) {
            productImageService.store(product, featuredImage, true);
        }
        if (images != null) {
            for (MultipartFile image : images) {
                if (image != null && !image.isEmpty()) {
                    productImageService.store(product, image, false);
                }
            }
        }
    }
}
