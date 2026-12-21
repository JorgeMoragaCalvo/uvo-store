package org.uvo.uvostore.controller.admin.catalog;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.enums.ProductType;
import org.uvo.uvostore.service.BusinessException;
import org.uvo.uvostore.service.catalog.AdminProductSearchCriteria;
import org.uvo.uvostore.service.catalog.AdminProductStatsDto;
import org.uvo.uvostore.service.catalog.BusinessTemplateService;
import org.uvo.uvostore.service.catalog.DeletionResultDto;
import org.uvo.uvostore.service.catalog.PosCatalogOwnership;
import org.uvo.uvostore.service.catalog.PosOwnershipDto;
import org.uvo.uvostore.service.catalog.ProductCreateCommand;
import org.uvo.uvostore.service.catalog.ProductDto;
import org.uvo.uvostore.service.catalog.ProductImageService;
import org.uvo.uvostore.service.catalog.ProductPricingDto;
import org.uvo.uvostore.service.catalog.ProductQueryService;
import org.uvo.uvostore.service.catalog.ProductService;
import org.uvo.uvostore.service.catalog.ProductSpecCommand;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.Arrays;
import java.util.List;

@io.swagger.v3.oas.annotations.tags.Tag(name = "Productos (admin)", description = "CRUD de productos, JWT bearer con rol ADMIN")
@io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/api/admin/products")
public class AdminProductController {

    // M8: sortField came straight from the query string into Sort.by(...), so any name that isn't a
    // real property blew up as a 500 (PropertyReferenceException) and every column of the entity was
    // orderable, including columns nobody sorts by. Same allowlist-with-silent-fallback that
    // ProductController:25,52 already used on the public side.
    private static final java.util.Set<String> ALLOWED_SORTS = java.util.Set.of("createdAt", "name", "price", "stock", "sku", "salesCount", "sortOrder");

    private final ProductService productService;
    private final ProductQueryService productQueryService;
    private final ProductImageService productImageService;
    private final PosCatalogOwnership posCatalogOwnership;
    private final ObjectMapper objectMapper;
    private final BusinessTemplateService businessTemplateService;
    private final org.uvo.uvostore.service.pos.PosCatalogCommandService posCatalogCommands;
    private final org.uvo.uvostore.service.pos.PosCatalogCommandSender posCatalogCommandSender;

    public AdminProductController(ProductService productService, ProductQueryService productQueryService,
                                  ProductImageService productImageService, PosCatalogOwnership posCatalogOwnership,
                                  ObjectMapper objectMapper, BusinessTemplateService businessTemplateService,
                                  org.uvo.uvostore.service.pos.PosCatalogCommandService posCatalogCommands,
                                  org.uvo.uvostore.service.pos.PosCatalogCommandSender posCatalogCommandSender) {
        this.productService = productService;
        this.productQueryService = productQueryService;
        this.productImageService = productImageService;
        this.posCatalogOwnership = posCatalogOwnership;
        this.objectMapper = objectMapper;
        this.businessTemplateService = businessTemplateService;
        this.posCatalogCommands = posCatalogCommands;
        this.posCatalogCommandSender = posCatalogCommandSender;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('products.view')")
    public Page<ProductDto> index(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) Boolean featured,
            @RequestParam(required = false) String stockStatus,
            @RequestParam(required = false) String priceRange,
            // V40. Sin él, los vigentes; con true, solo los descontinuados.
            @RequestParam(defaultValue = "false") boolean discontinued,
            @RequestParam(defaultValue = "createdAt") String sortField,
            @RequestParam(defaultValue = "desc") String sortDirection,
            @RequestParam(defaultValue = "15") int perPage,
            @RequestParam(defaultValue = "1") int page
    ) {
        ProductType productType = type == null || type.isBlank() ? null : ProductType.valueOf(type.toUpperCase());
        AdminProductSearchCriteria criteria = new AdminProductSearchCriteria(
                search, productType, categoryId, active, featured, stockStatus, priceRange, discontinued);
        String safeSort = ALLOWED_SORTS.contains(sortField) ? sortField : "createdAt";
        Sort.Direction direction = "asc".equalsIgnoreCase(sortDirection) ? Sort.Direction.ASC : Sort.Direction.DESC;
        return productQueryService.searchAdmin(criteria, PageRequest.of(Math.max(page - 1, 0), Math.min(perPage, 100), Sort.by(direction, safeSort)));
    }

    @GetMapping("/stats")
    @PreAuthorize("hasAuthority('products.view')")
    public AdminProductStatsDto stats() {
        return productQueryService.getStats();
    }

    // Etapa 2 por rubro. Los nombres de características ya usados en la tienda, para autocompletar.
    @GetMapping("/spec-names")
    @PreAuthorize("hasAuthority('products.view')")
    public List<String> specNames() {
        return productQueryService.specNames();
    }

    // Etapa 4 por rubro. Los que sugiere la plantilla de su rubro. Aparte de los usados: el formulario los ofrece como
    // botones.
    @GetMapping("/spec-suggestions")
    @PreAuthorize("hasAuthority('products.view')")
    public List<String> specSuggestions() {
        return businessTemplateService.suggestedSpecs();
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('products.view')")
    public ProductDto show(@PathVariable Long id) {
        return productQueryService.getById(id);
    }

    // POS-2: qué campos bloquea el formulario. El PUT hace cumplir lo mismo por su cuenta.
    @GetMapping("/{id}/pos-ownership")
    @PreAuthorize("hasAuthority('products.view')")
    public PosOwnershipDto posOwnership(@PathVariable Long id) {
        return posCatalogOwnership.forProduct(id);
    }

    // Ofertas desde el panel. Los precios guardados, sin la oferta aplicada: el ProductDto trae el precio
    // vigente, que no sirve para editar el precio normal.
    @GetMapping("/{id}/pricing")
    @PreAuthorize("hasAuthority('products.view')")
    public ProductPricingDto pricing(@PathVariable Long id) {
        return productQueryService.getPricing(id);
    }

    @PostMapping(consumes = "multipart/form-data")
    @PreAuthorize("hasAuthority('products.manage')")
    public ProductDto create(@ModelAttribute ProductRequest request) {
        ProductCreateCommand command = toCommand(request);
        Product product = "variable".equalsIgnoreCase(request.productType())
                ? productService.createVariableProduct(command, List.of())
                : productService.createSimpleProduct(command);
        return productQueryService.getById(product.getId());
    }

    @PutMapping(value = "/{id}", consumes = "multipart/form-data")
    @PreAuthorize("hasAuthority('products.manage')")
    public ProductDto update(@PathVariable Long id, @ModelAttribute ProductRequest request) {
        Product product = productService.updateProduct(id, toCommand(request));
        // F4 (S2): lo que la edición mandó a UvoPOS se intenta ya, con la transacción cerrada; si el POS no responde,
        // lo retoma el despachador.
        posCatalogCommandSender.attemptPending(product.getId());
        return productQueryService.getById(product.getId());
    }

    /** F4 (S3). Resolver un cambio en conflicto: {@code {"choices": {"price": "mine", "name": "theirs"}}}. */
    @PostMapping("/{id}/pos-commands/{commandId}/resolve")
    @PreAuthorize("hasAuthority('products.manage') and hasAuthority('pos_catalog.manage')")
    public PosOwnershipDto resolvePosCommand(@PathVariable Long id, @PathVariable Long commandId,
                                             @RequestBody ResolvePosCommandRequest request) {
        posCatalogCommands.resolve(id, commandId, request.choices());
        posCatalogCommandSender.attemptPending(id);
        return posCatalogOwnership.forProduct(id);
    }

    /** F4 (S3). Descartar un cambio rechazado o en conflicto: se queda lo del POS. */
    @PostMapping("/{id}/pos-commands/{commandId}/discard")
    @PreAuthorize("hasAuthority('products.manage') and hasAuthority('pos_catalog.manage')")
    public PosOwnershipDto discardPosCommand(@PathVariable Long id, @PathVariable Long commandId) {
        posCatalogCommands.discard(id, commandId);
        return posCatalogOwnership.forProduct(id);
    }

    public record ResolvePosCommandRequest(java.util.Map<String, String> choices) {
    }

    /** F4. La insignia de la lista: vínculo con UvoPOS y el último cambio abierto o rechazado, por producto. */
    @GetMapping("/pos-sync-status")
    @PreAuthorize("hasAuthority('products.view')")
    public java.util.List<org.uvo.uvostore.service.pos.PosCatalogCommandService.ProductSyncStatus> posSyncStatus(
            @RequestParam(name = "ids") java.util.List<Long> ids) {
        if (ids.size() > 200) {
            throw new org.uvo.uvostore.service.BusinessException("Como máximo 200 productos por consulta.");
        }
        return posCatalogCommands.syncStatus(ids);
    }

    /** F4. Qué puede mandar al POS esta persona en esta tienda: el formulario de alta y las categorías lo leen. */
    @GetMapping("/pos-capabilities")
    @PreAuthorize("hasAuthority('products.view')")
    public org.uvo.uvostore.service.pos.PosCatalogCommandService.Capabilities posCapabilities() {
        return posCatalogCommands.capabilities();
    }

    /** F4 (S6). Ajustar el stock en el POS: un movimiento con motivo, nunca un saldo (contrato v2 §7). */
    @PostMapping("/{id}/pos-stock-adjustments")
    @PreAuthorize("hasAuthority('products.manage') and hasAuthority('pos_stock.manage')")
    public PosOwnershipDto adjustPosStock(@PathVariable Long id, @RequestBody PosStockAdjustmentRequest request) {
        posCatalogCommands.requestStockAdjustment(id, request.delta(), request.reason(), request.note());
        posCatalogCommandSender.attemptPending(id);
        return posCatalogOwnership.forProduct(id);
    }

    public record PosStockAdjustmentRequest(Integer delta, String reason, String note) {
    }

    /** F4 (S4). Crear en UvoPOS un producto que solo está en la tienda. */
    @PostMapping("/{id}/pos-publish")
    @PreAuthorize("hasAuthority('products.manage') and hasAuthority('pos_catalog.manage')")
    public PosOwnershipDto publishToPos(@PathVariable Long id) {
        posCatalogCommands.publishProduct(id);
        posCatalogCommandSender.attemptPending(id);
        return posCatalogOwnership.forProduct(id);
    }

    // Same shape as AdminCategoryController's DELETE /{id}/image, but per-image because products
    // have a gallery. Returns the refreshed product so the form can re-render from the response
    // instead of firing a second request.
    @DeleteMapping("/{id}/images/{imageId}")
    @PreAuthorize("hasAuthority('products.manage')")
    public ProductDto removeImage(@PathVariable Long id, @PathVariable Long imageId) {
        productImageService.removeImage(id, imageId);
        return productQueryService.getById(id);
    }

    // V40. 200 con lo que pasó, en vez de 204: con ventas o vínculo con el POS el producto se descontinúa, y el panel
    // tiene que decirlo.
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('products.manage')")
    public DeletionResultDto delete(@PathVariable Long id) {
        DeletionResultDto result = new DeletionResultDto(productService.deleteProduct(id));
        // F4. La baja de un producto vinculado se intenta mandar a UvoPOS ya.
        posCatalogCommandSender.attemptPending(id);
        return result;
    }

    @PostMapping("/{id}/restore")
    @PreAuthorize("hasAuthority('products.manage')")
    public ProductDto restore(@PathVariable Long id) {
        Product product = productService.restoreProduct(id);
        posCatalogCommandSender.attemptPending(id);
        return productQueryService.getById(product.getId());
    }

    @PostMapping("/{id}/toggle-active")
    @PreAuthorize("hasAuthority('products.manage')")
    public ProductDto toggleActive(@PathVariable Long id) {
        Product product = productService.toggleActive(id);
        // F6: con la publicación en manos de UvoPOS, el interruptor deja un comando; se intenta ya, como al guardar.
        posCatalogCommandSender.attemptPending(id);
        return productQueryService.getById(product.getId());
    }

    @PostMapping("/{id}/toggle-featured")
    @PreAuthorize("hasAuthority('products.manage')")
    public ProductDto toggleFeatured(@PathVariable Long id) {
        Product product = productService.toggleFeatured(id);
        return productQueryService.getById(product.getId());
    }

    private ProductCreateCommand toCommand(ProductRequest r) {
        return new ProductCreateCommand(
                r.name(), r.shortDescription(), r.description(), r.categoryId(), r.brandId(), r.posProductId(),
                r.active(), r.isFeatured(), r.metaTitle(), r.metaDescription(), r.isNew(), r.newUntil(),
                r.sortOrder(), r.isOnSale(), r.salePrice(), r.discountPercentage(), r.saleStartsAt(), r.saleEndsAt(),
                r.sku(), r.price(), r.stock(), r.manageStock(), parseSpecs(r.specs()),
                r.weight(), r.pickupOnly(),
                r.featuredImage(), r.images()
        );
    }

    private List<ProductSpecCommand> parseSpecs(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            ProductSpecCommand[] specs = objectMapper.readValue(json, ProductSpecCommand[].class);
            return specs == null ? null : Arrays.asList(specs);
        } catch (JacksonException e) {
            throw new BusinessException("No se pudieron leer las características del producto.");
        }
    }
}
