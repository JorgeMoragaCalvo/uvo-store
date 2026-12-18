package org.uvo.uvostore.controller.catalog;

import org.springframework.beans.propertyeditors.StringArrayPropertyEditor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.uvo.uvostore.entity.catalog.enums.ProductType;
import org.uvo.uvostore.service.catalog.ProductDto;
import org.uvo.uvostore.service.catalog.ProductFacetService;
import org.uvo.uvostore.service.catalog.ProductFacetsDto;
import org.uvo.uvostore.service.catalog.ProductFilterParams;
import org.uvo.uvostore.service.catalog.ProductQueryService;
import org.uvo.uvostore.service.catalog.ProductSearchCriteria;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

@io.swagger.v3.oas.annotations.tags.Tag(name = "Catálogo (público)", description = "Productos visibles en el storefront, sin autenticación")
@RestController
@RequestMapping("/api/v1/products")
public class ProductController {

    private static final Set<String> ALLOWED_SORTS = Set.of("name", "price", "createdAt", "stock");

    private final ProductQueryService productQueryService;
    private final ProductFacetService productFacetService;

    public ProductController(ProductQueryService productQueryService, ProductFacetService productFacetService) {
        this.productQueryService = productQueryService;
        this.productFacetService = productFacetService;
    }

    // Etapa 3 por rubro. Los filtros repetibles llegan tal cual. Sin esto, Spring separa por comas un parámetro que
    // viene una sola vez, y «2,5 mm» serían dos valores.
    @InitBinder
    void keepCommas(WebDataBinder binder) {
        binder.registerCustomEditor(String[].class, new StringArrayPropertyEditor(null));
    }

    @GetMapping
    public Page<ProductDto> index(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String category,
            // Etapa 3 por rubro. Repetibles: brand=nike&brand=adidas, attr=talla:m, spec=material:algodon. Dentro de un
            // filtro se combinan con «o»; entre filtros, con «y».
            @RequestParam(required = false) String[] brand,
            @RequestParam(required = false) String[] attr,
            @RequestParam(required = false) String[] spec,
            @RequestParam(required = false) String type,
            @RequestParam(required = false, defaultValue = "false") boolean featured,
            @RequestParam(name = "in_stock", required = false, defaultValue = "false") boolean inStock,
            @RequestParam(name = "is_new", required = false, defaultValue = "false") boolean isNew,
            @RequestParam(name = "on_sale", required = false, defaultValue = "false") boolean onSale,
            @RequestParam(name = "min_price", required = false) BigDecimal minPrice,
            @RequestParam(name = "max_price", required = false) BigDecimal maxPrice,
            @RequestParam(name = "sort_by", required = false, defaultValue = "createdAt") String sortBy,
            @RequestParam(name = "sort_order", required = false, defaultValue = "desc") String sortOrder,
            @RequestParam(name = "per_page", required = false, defaultValue = "12") int perPage,
            @RequestParam(required = false, defaultValue = "1") int page
    ) {
        ProductSearchCriteria criteria = criteria(search, category, brand, attr, spec, type, featured, inStock, isNew,
                onSale, minPrice, maxPrice);

        String sortField = ALLOWED_SORTS.contains(sortBy) ? sortBy : "createdAt";
        Sort.Direction direction = "asc".equalsIgnoreCase(sortOrder) ? Sort.Direction.ASC : Sort.Direction.DESC;
        int safePerPage = Math.min(perPage, 100);
        int safePage = Math.max(page - 1, 0);

        return productQueryService.search(criteria, PageRequest.of(safePage, safePerPage, Sort.by(direction, sortField)));
    }

    /** Etapa 3 por rubro. Las opciones de los filtros, con cuántos productos hay en cada una. Recibe los del listado. */
    @GetMapping("/facets")
    public ProductFacetsDto facets(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String[] brand,
            @RequestParam(required = false) String[] attr,
            @RequestParam(required = false) String[] spec,
            @RequestParam(required = false) String type,
            @RequestParam(required = false, defaultValue = "false") boolean featured,
            @RequestParam(name = "in_stock", required = false, defaultValue = "false") boolean inStock,
            @RequestParam(name = "is_new", required = false, defaultValue = "false") boolean isNew,
            @RequestParam(name = "on_sale", required = false, defaultValue = "false") boolean onSale,
            @RequestParam(name = "min_price", required = false) BigDecimal minPrice,
            @RequestParam(name = "max_price", required = false) BigDecimal maxPrice
    ) {
        return productFacetService.facets(criteria(search, category, brand, attr, spec, type, featured, inStock, isNew,
                onSale, minPrice, maxPrice));
    }

    @GetMapping("/featured")
    public List<ProductDto> featured() {
        return productQueryService.featured(8);
    }

    @GetMapping("/{slug}")
    public ProductDto show(@PathVariable String slug) {
        return productQueryService.getBySlug(slug);
    }

    @GetMapping("/{slug}/related")
    public List<ProductDto> related(@PathVariable String slug) {
        return productQueryService.related(slug, 4);
    }

    private static ProductSearchCriteria criteria(String search, String category, String[] brand, String[] attr,
                                                  String[] spec, String type, boolean featured, boolean inStock,
                                                  boolean isNew, boolean onSale, BigDecimal minPrice,
                                                  BigDecimal maxPrice) {
        ProductType productType = type == null ? null : ProductType.valueOf(type.toUpperCase());
        ProductFilterParams filters = ProductFilterParams.of(brand, attr, spec);
        return new ProductSearchCriteria(search, category, filters.brands(), filters.attributes(), filters.specs(),
                productType, featured, inStock, isNew, onSale, minPrice, maxPrice);
    }
}
