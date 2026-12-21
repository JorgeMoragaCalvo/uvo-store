package org.uvo.uvostore.controller.pos;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.security.PosRequestGuard;
import org.uvo.uvostore.service.pos.PosCatalogStateService;
import org.uvo.uvostore.service.pos.PosInitialLoadService;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Contrato v2: los avisos de catálogo de AlfozAPI (§5) y la carga inicial que hace el asistente de FrontPOS (§10). Todo
 * en snake_case y firmado con la llave POS→tienda y {@code X-Uvo-Contract: 2}. La empresa es la de la llave (F01).
 */
@io.swagger.v3.oas.annotations.tags.Tag(name = "Sincronización POS",
        description = "Contrato v2: avisos de catálogo y carga inicial, firma UVO-HMAC-SHA256 con X-Uvo-Contract: 2")
@RestController
public class PosCatalogV2Controller {

    private final PosCatalogStateService stateService;
    private final PosInitialLoadService initialLoad;

    public PosCatalogV2Controller(PosCatalogStateService stateService, PosInitialLoadService initialLoad) {
        this.stateService = stateService;
        this.initialLoad = initialLoad;
    }

    public record ProductStateRequest(@NotBlank String event, @JsonProperty("event_id") String eventId,
                                      @JsonProperty("company_id") Long companyId,
                                      @JsonProperty("occurred_at") OffsetDateTime occurredAt,
                                      @NotNull(message = "Falta data") @Valid ProductData data) {
    }

    public record ProductData(@JsonProperty("product_id") @NotNull(message = "Falta product_id") Long productId,
                              @NotNull(message = "Falta version") Long version, String sku, String barcode,
                              @NotBlank(message = "Falta name") String name,
                              @NotNull(message = "Falta price") Long price,
                              @JsonProperty("tax_exempt") boolean taxExempt, String kind,
                              @JsonProperty("stock_web") Long stockWeb,
                              @JsonProperty("category_id") Long categoryId, boolean active, boolean published,
                              @JsonProperty("client_ref") String clientRef) {
    }

    public record CategoryStateRequest(@NotBlank String event, @JsonProperty("event_id") String eventId,
                                       @JsonProperty("company_id") Long companyId,
                                       @JsonProperty("occurred_at") OffsetDateTime occurredAt,
                                       @NotNull(message = "Falta data") @Valid CategoryData data) {
    }

    public record CategoryData(@JsonProperty("category_id") @NotNull(message = "Falta category_id") Long categoryId,
                               @NotNull(message = "Falta version") Long version, String name, boolean active) {
    }

    public record CatalogRequest(String cursor, Integer limit) {
    }

    public record LinksRequest(@JsonProperty("dry_run") boolean dryRun, @NotNull(message = "Faltan links") List<Link> links) {
    }

    public record Link(@JsonProperty("client_ref") String clientRef, @JsonProperty("product_id") Long productId) {
    }

    @PostMapping("/api/webhooks/pos/product-state")
    public ResponseEntity<Map<String, Object>> productState(@RequestAttribute("posConnection") PosConnection connection,
                                                            @Valid @RequestBody ProductStateRequest request) {
        PosRequestGuard.companyIdOf(connection, request.companyId());
        ProductData d = request.data();
        PosCatalogStateService.Outcome outcome = stateService.applyProduct(connection,
                new PosCatalogStateService.ProductState(d.productId(), d.version(), d.sku(), d.barcode(), d.name(),
                        d.price(), d.taxExempt(), d.kind(), d.stockWeb(), d.categoryId(), d.active(), d.published(),
                        d.clientRef()));
        return answer(outcome);
    }

    @PostMapping("/api/webhooks/pos/category-state")
    public ResponseEntity<Map<String, Object>> categoryState(@RequestAttribute("posConnection") PosConnection connection,
                                                             @Valid @RequestBody CategoryStateRequest request) {
        PosRequestGuard.companyIdOf(connection, request.companyId());
        CategoryData d = request.data();
        return answer(stateService.applyCategory(connection,
                new PosCatalogStateService.CategoryState(d.categoryId(), d.version(), d.name(), d.active())));
    }

    @PostMapping("/api/sync/v2/catalog")
    public Map<String, Object> catalog(@RequestAttribute("posConnection") PosConnection connection,
                                       @RequestBody(required = false) CatalogRequest request) {
        PosInitialLoadService.Page page = initialLoad.catalogPage(connection,
                request == null ? null : request.cursor(), request == null ? null : request.limit());
        List<Map<String, Object>> data = page.data().stream().map(item -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("client_ref", item.clientRef());
            row.put("type", item.type());
            if (item.parentName() != null) {
                row.put("parent_name", item.parentName());
                row.put("attributes", item.attributes());
            }
            row.put("sku", item.sku());
            row.put("barcode", item.barcode());
            row.put("name", item.name());
            row.put("price", item.price());
            row.put("stock", item.stock());
            row.put("linked_product_id", item.linkedProductId());
            return row;
        }).toList();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", true);
        body.put("data", data);
        body.put("next_cursor", page.nextCursor());
        return body;
    }

    @PostMapping("/api/sync/v2/links")
    public Map<String, Object> links(@RequestAttribute("posConnection") PosConnection connection,
                                     @Valid @RequestBody LinksRequest request) {
        List<PosInitialLoadService.PairResult> results = initialLoad.links(connection, request.dryRun(),
                request.links().stream().map(l -> new PosInitialLoadService.Pair(l.clientRef(), l.productId())).toList());
        List<Map<String, Object>> rows = results.stream().map(r -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("client_ref", r.clientRef());
            row.put("product_id", r.productId());
            row.put("status", r.status());
            row.put("message", r.message());
            return row;
        }).toList();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", true);
        body.put("dry_run", request.dryRun());
        body.put("results", rows);
        return body;
    }

    private static ResponseEntity<Map<String, Object>> answer(PosCatalogStateService.Outcome outcome) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (outcome.kind() == PosCatalogStateService.Kind.CONFLICT) {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("code", "VALIDATION");
            error.put("message", outcome.message());
            error.put("details", Map.of());
            body.put("success", false);
            body.put("error", error);
            return ResponseEntity.badRequest().body(body);
        }
        body.put("success", true);
        body.put("ignored", outcome.kind() == PosCatalogStateService.Kind.IGNORED);
        body.put("message", outcome.message());
        body.put("log_id", outcome.log().getId());
        return ResponseEntity.ok(body);
    }
}
