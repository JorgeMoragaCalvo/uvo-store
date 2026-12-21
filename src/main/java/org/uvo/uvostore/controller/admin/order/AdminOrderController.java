package org.uvo.uvostore.controller.admin.order;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.uvo.uvostore.service.order.AdminOrderDetailDto;
import org.uvo.uvostore.service.order.AdminOrderQueryService;
import org.uvo.uvostore.service.order.AdminOrderSearchCriteria;
import org.uvo.uvostore.service.order.AdminOrderService;
import org.uvo.uvostore.service.order.AdminOrderStatsDto;
import org.uvo.uvostore.service.order.AdminOrderSummaryDto;
import org.uvo.uvostore.service.payment.RefundCommand;
import org.uvo.uvostore.service.payment.RefundService;
import org.uvo.uvostore.service.payment.ResolveRefundCommand;

import java.time.LocalDate;

@io.swagger.v3.oas.annotations.tags.Tag(name = "Órdenes (admin)", description = "Gestión de órdenes de la tienda, JWT bearer con rol ADMIN")
@io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/api/admin/orders")
public class AdminOrderController {

    // M8: sortField came straight from the query string into Sort.by(...), so any name that isn't a
    // real property blew up as a 500 (PropertyReferenceException) and every column of the entity was
    // orderable, including the password hash on the user listing. Same allowlist-with-silent-fallback that
    // ProductController:25,52 already used on the public side.
    private static final java.util.Set<String> ALLOWED_SORTS = java.util.Set.of("createdAt", "orderNumber", "total", "status", "paymentStatus", "customerEmail");

    private final AdminOrderQueryService adminOrderQueryService;
    private final AdminOrderService adminOrderService;
    private final RefundService refundService;

    public AdminOrderController(AdminOrderQueryService adminOrderQueryService, AdminOrderService adminOrderService,
                                RefundService refundService) {
        this.adminOrderQueryService = adminOrderQueryService;
        this.adminOrderService = adminOrderService;
        this.refundService = refundService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('orders.view')")
    public Page<AdminOrderSummaryDto> index(
            @RequestParam(defaultValue = "all") String tab,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String paymentStatus,
            // V47. AAAA-MM-DD: las órdenes para entregar o retirar ese día.
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate deliveryDate,
            @RequestParam(defaultValue = "createdAt") String sortField,
            @RequestParam(defaultValue = "desc") String sortDirection,
            @RequestParam(defaultValue = "1") int page
    ) {
        String safeSort = ALLOWED_SORTS.contains(sortField) ? sortField : "createdAt";
        Sort.Direction direction = "asc".equalsIgnoreCase(sortDirection) ? Sort.Direction.ASC : Sort.Direction.DESC;
        return adminOrderQueryService.search(
                new AdminOrderSearchCriteria(tab, search, paymentStatus, deliveryDate),
                PageRequest.of(Math.max(page - 1, 0), 20, Sort.by(direction, safeSort)));
    }

    @GetMapping("/stats")
    @PreAuthorize("hasAuthority('orders.view')")
    public AdminOrderStatsDto stats() {
        return adminOrderQueryService.getStats();
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('orders.view')")
    public AdminOrderDetailDto show(@PathVariable Long id) {
        return adminOrderQueryService.getById(id);
    }

    /**
     * S12, contrato v2 §6.7. El PDF del documento que el POS emitió por la venta, tal como la tienda lo trajo. Lleva
     * el nombre y el RUT del comprador: {@code no-store}, y como descarga, nunca para mostrar dentro de la página.
     */
    @GetMapping("/{id}/pos-documents/{documentId}/pdf")
    @PreAuthorize("hasAuthority('orders.view')")
    public ResponseEntity<byte[]> posDocumentPdf(@PathVariable Long id, @PathVariable Long documentId) {
        AdminOrderQueryService.PosDocumentPdf pdf = adminOrderQueryService.getPosDocumentPdf(id, documentId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDisposition(ContentDisposition.attachment().filename(pdf.fileName()).build());
        headers.setCacheControl(CacheControl.noStore());
        return ResponseEntity.ok().headers(headers).body(pdf.content());
    }

    /** Contrato v2 §9. El PDF de una nota de crédito de la venta, con las mismas reglas que el de la boleta. */
    @GetMapping("/{id}/pos-documents/{documentId}/credit-notes/{reversalSeq}/pdf")
    @PreAuthorize("hasAuthority('orders.view')")
    public ResponseEntity<byte[]> creditNotePdf(@PathVariable Long id, @PathVariable Long documentId,
                                                @PathVariable int reversalSeq) {
        AdminOrderQueryService.PosDocumentPdf pdf = adminOrderQueryService.getCreditNotePdf(id, documentId, reversalSeq);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDisposition(ContentDisposition.attachment().filename(pdf.fileName()).build());
        headers.setCacheControl(CacheControl.noStore());
        return ResponseEntity.ok().headers(headers).body(pdf.content());
    }

    @PostMapping("/{id}/mark-processing")
    @PreAuthorize("hasAuthority('orders.manage')")
    public AdminOrderDetailDto markProcessing(@PathVariable Long id) {
        return adminOrderService.markProcessing(id);
    }

    @PostMapping("/{id}/mark-shipped")
    @PreAuthorize("hasAuthority('orders.manage')")
    public AdminOrderDetailDto markShipped(@PathVariable Long id) {
        return adminOrderService.markShipped(id);
    }

    @PostMapping("/{id}/mark-delivered")
    @PreAuthorize("hasAuthority('orders.manage')")
    public AdminOrderDetailDto markDelivered(@PathVariable Long id) {
        return adminOrderService.markDelivered(id);
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAuthority('orders.manage')")
    public AdminOrderDetailDto cancel(@PathVariable Long id) {
        return adminOrderService.cancelOrder(id);
    }

    @PutMapping("/{id}/status")
    @PreAuthorize("hasAuthority('orders.manage')")
    public AdminOrderDetailDto updateStatus(@PathVariable Long id, @RequestBody StatusRequest request) {
        return adminOrderService.updateStatus(id, request.status());
    }

    @PutMapping("/{id}/payment-status")
    @PreAuthorize("hasAuthority('orders.manage')")
    public AdminOrderDetailDto updatePaymentStatus(@PathVariable Long id, @RequestBody StatusRequest request) {
        return adminOrderService.updatePaymentStatus(id, request.status());
    }

    @PostMapping("/{id}/tracking")
    @PreAuthorize("hasAuthority('orders.manage')")
    public AdminOrderDetailDto saveTracking(@PathVariable Long id, @RequestBody TrackingRequest request) {
        return adminOrderService.saveTracking(id, request.trackingNumber());
    }

    /**
     * GAP-03. Vuelve a descontar las líneas de una orden cobrada sin stock, por si llegó reposición. Si ya no falta
     * ninguna, la orden se puede despachar.
     */
    @PostMapping("/{id}/stock-shortage/retry")
    @PreAuthorize("hasAuthority('orders.manage')")
    public AdminOrderDetailDto retryStock(@PathVariable Long id) {
        return adminOrderService.retryStock(id);
    }

    /** GAP-03. Desbloquea el despacho de una orden cobrada sin stock con una nota de cómo se resolvió. Auditado. */
    @PostMapping("/{id}/stock-shortage/release")
    @PreAuthorize("hasAuthority('orders.manage')")
    public AdminOrderDetailDto releaseStockShortage(@PathVariable Long id, @RequestBody StockShortageReleaseRequest request) {
        return adminOrderService.releaseStockShortage(id, request.note());
    }

    // G4. Permiso propio y no 'orders.manage': ese lo tiene cualquiera que despache pedidos, y esto
    // mueve dinero de vuelta. V19 se lo concede a quien ya tenga orders.manage, así que nadie pierde
    // acceso el día del despliegue — pero a partir de ahí se puede quitar por separado.
    @PostMapping("/{id}/refund")
    @PreAuthorize("hasAuthority('orders.refund')")
    public AdminOrderDetailDto refund(@PathVariable Long id, @RequestBody @jakarta.validation.Valid RefundRequest request,
                                      org.springframework.security.core.Authentication authentication) {
        refundService.refund(command(id, request, authentication));
        return adminOrderQueryService.getById(id);
    }

    /**
     * Registra un reembolso que ya se hizo en el panel de la pasarela. No mueve dinero: solo evita
     * que la base siga diciendo que la orden está cobrada cuando ya no lo está.
     */
    @PostMapping("/{id}/refund/external")
    @PreAuthorize("hasAuthority('orders.refund')")
    public AdminOrderDetailDto recordExternalRefund(@PathVariable Long id, @RequestBody @jakarta.validation.Valid RefundRequest request,
                                                    org.springframework.security.core.Authentication authentication) {
        refundService.recordExternal(command(id, request, authentication));
        return adminOrderQueryService.getById(id);
    }

    /**
     * GAP-02. Resuelve un reembolso que quedó PENDING porque no se supo qué hizo la pasarela, con lo que el operador
     * comprobó en su panel. No mueve dinero.
     */
    @PostMapping("/{id}/refunds/{refundId}/resolve")
    @PreAuthorize("hasAuthority('orders.refund')")
    public AdminOrderDetailDto resolveRefund(@PathVariable Long id, @PathVariable Long refundId,
                                             @RequestBody @jakarta.validation.Valid ResolveRefundRequest request) {
        refundService.resolve(new ResolveRefundCommand(id, refundId, request.outcome(), request.reference(), request.note()));
        return adminOrderQueryService.getById(id);
    }

    private RefundCommand command(Long id, RefundRequest request,
                                  org.springframework.security.core.Authentication authentication) {
        return new RefundCommand(id, request.amount(), request.reason(), currentUserId(authentication),
                request.returnLines(), Boolean.TRUE.equals(request.returnShipping()), Boolean.TRUE.equals(request.restock()));
    }

    private Long currentUserId(org.springframework.security.core.Authentication authentication) {
        return ((org.uvo.uvostore.security.AuthPrincipal) authentication.getPrincipal()).id();
    }
}
