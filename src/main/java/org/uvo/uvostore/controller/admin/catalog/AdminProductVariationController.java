package org.uvo.uvostore.controller.admin.catalog;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.uvo.uvostore.service.catalog.ProductDto;
import org.uvo.uvostore.service.catalog.ProductQueryService;
import org.uvo.uvostore.service.catalog.ProductVariationService;
import org.uvo.uvostore.service.catalog.VariationCommand;
import org.uvo.uvostore.service.pos.PosVariantLinkService;

import java.util.List;

@io.swagger.v3.oas.annotations.tags.Tag(name = "Variaciones de producto (admin)", description = "CRUD de variaciones de un producto, JWT bearer con rol ADMIN")
@io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/api/admin/products/{productId}/variations")
public class AdminProductVariationController {

    private final ProductVariationService productVariationService;
    private final ProductQueryService productQueryService;
    private final PosVariantLinkService linkService;
    private final org.uvo.uvostore.service.pos.PosCatalogCommandService posCatalogCommands;
    private final org.uvo.uvostore.service.pos.PosCatalogCommandSender posCatalogCommandSender;
    private final org.uvo.uvostore.service.catalog.PosCatalogOwnership posCatalogOwnership;
    private final org.uvo.uvostore.repository.ProductRepository productRepository;

    public AdminProductVariationController(ProductVariationService productVariationService,
                                           ProductQueryService productQueryService, PosVariantLinkService linkService,
                                           org.uvo.uvostore.service.pos.PosCatalogCommandService posCatalogCommands,
                                           org.uvo.uvostore.service.pos.PosCatalogCommandSender posCatalogCommandSender,
                                           org.uvo.uvostore.service.catalog.PosCatalogOwnership posCatalogOwnership,
                                           org.uvo.uvostore.repository.ProductRepository productRepository) {
        this.posCatalogCommands = posCatalogCommands;
        this.posCatalogCommandSender = posCatalogCommandSender;
        this.posCatalogOwnership = posCatalogOwnership;
        this.productRepository = productRepository;
        this.productVariationService = productVariationService;
        this.productQueryService = productQueryService;
        this.linkService = linkService;
    }

    /** F4. Qué se puede hacer desde aquí con cada variante vinculada: editar SKU y precio, y ajustar su stock. */
    public record VariantCommandCapabilities(Long variationId, boolean canEdit, boolean canAdjustStock) {
    }

    @GetMapping("/pos-commands")
    @PreAuthorize("hasAuthority('products.view')")
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public java.util.List<VariantCommandCapabilities> posCommandCapabilities(@PathVariable Long productId) {
        var product = productRepository.findById(productId)
                .filter(p -> p.getStore().getId().equals(org.uvo.uvostore.security.TenantContext.requireStoreId()))
                .orElseThrow(() -> new java.util.NoSuchElementException("Product " + productId + " not found"));
        return product.getVariations().stream().map(v -> {
            var c = posCatalogCommands.variantCapabilities(product, v.getId());
            return new VariantCommandCapabilities(v.getId(), c.canEdit(), c.canAdjustStock());
        }).toList();
    }

    /** F4 (contrato v2 §6.3). El SKU y el precio de una variante vinculada se piden a UvoPOS. */
    @PostMapping("/{variationId}/pos-edit")
    @PreAuthorize("hasAuthority('products.manage') and hasAuthority('pos_catalog.manage')")
    public org.uvo.uvostore.service.catalog.PosOwnershipDto editInPos(@PathVariable Long productId,
                                                                      @PathVariable Long variationId,
                                                                      @RequestBody PosVariantEditRequest request) {
        posCatalogCommands.requestVariantEdit(productId, variationId, request.sku(), request.price());
        posCatalogCommandSender.attemptPending(productId);
        return posCatalogOwnership.forProduct(productId);
    }

    public record PosVariantEditRequest(String sku, java.math.BigDecimal price) {
    }

    /** F4 (contrato v2 §7). Un ajuste de stock con motivo sobre una variante vinculada. */
    @PostMapping("/{variationId}/pos-stock-adjustments")
    @PreAuthorize("hasAuthority('products.manage') and hasAuthority('pos_stock.manage')")
    public org.uvo.uvostore.service.catalog.PosOwnershipDto adjustInPos(@PathVariable Long productId,
                                                                        @PathVariable Long variationId,
                                                                        @RequestBody AdminProductController.PosStockAdjustmentRequest request) {
        posCatalogCommands.requestVariantStockAdjustment(productId, variationId, request.delta(), request.reason(),
                request.note());
        posCatalogCommandSender.attemptPending(productId);
        return posCatalogOwnership.forProduct(productId);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('products.manage')")
    public ProductDto add(@PathVariable Long productId, @RequestBody VariationRequest request) {
        productVariationService.addVariation(productId, toCommand(request));
        return productQueryService.getById(productId);
    }

    @PutMapping("/{variationId}")
    @PreAuthorize("hasAuthority('products.manage')")
    public ProductDto update(@PathVariable Long productId, @PathVariable Long variationId, @RequestBody VariationRequest request) {
        productVariationService.updateVariation(productId, variationId, toCommand(request));
        return productQueryService.getById(productId);
    }

    @DeleteMapping("/{variationId}")
    @PreAuthorize("hasAuthority('products.manage')")
    public ResponseEntity<Void> delete(@PathVariable Long productId, @PathVariable Long variationId) {
        productVariationService.deleteVariation(productId, variationId);
        return ResponseEntity.noContent().build();
    }

    /** IMP-08. Qué Producto del POS es cada variante del producto. Solo el panel: el storefront no ve ids del POS. */
    @GetMapping("/pos-links")
    @PreAuthorize("hasAuthority('products.view')")
    public List<PosVariantLinkService.Link> posLinks(@PathVariable Long productId) {
        return linkService.linksOf(productId);
    }

    /** IMP-08. Vincula la variante a un Producto del POS (contrato §4): su SKU, precio y stock pasan a ser del POS. */
    @PutMapping("/{variationId}/pos-link")
    @PreAuthorize("hasAuthority('products.manage')")
    public PosVariantLinkService.Link link(@PathVariable Long productId, @PathVariable Long variationId,
                                           @RequestBody PosLinkRequest request) {
        return linkService.link(productId, variationId, request.posProductId());
    }

    @DeleteMapping("/{variationId}/pos-link")
    @PreAuthorize("hasAuthority('products.manage')")
    public ResponseEntity<Void> unlink(@PathVariable Long productId, @PathVariable Long variationId) {
        linkService.unlink(productId, variationId);
        return ResponseEntity.noContent().build();
    }

    public record PosLinkRequest(Long posProductId) {
    }

    private VariationCommand toCommand(VariationRequest r) {
        return new VariationCommand(r.attributeValueIdsByAttributeId(), r.price(), r.stock(), r.sku(),
                r.compareAtPrice(), r.weight(), r.imageId(), r.active());
    }
}
