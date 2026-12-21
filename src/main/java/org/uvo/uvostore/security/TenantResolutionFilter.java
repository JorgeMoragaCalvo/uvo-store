package org.uvo.uvostore.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.NonNull;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.entity.tenant.enums.BillingState;
import org.uvo.uvostore.service.platform.StoreEntitlementService;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

// Resolves which Store a request belongs to from the Host header. The hostname -> Store lookup
// itself lives in StoreHostResolver, shared with the CORS allowlist (A2).
//
// Leaves TenantContext empty (not an error) when nothing resolves — routes that don't need a
// tenant this way (POS sync/webhooks, which resolve their store via companyId instead;
// actuator/health; swagger; platform onboarding, which creates the store) simply never read
// TenantContext, so they're unaffected. Store-only routes get a 404 instead (IMP-05, isStoreRoute).
//
// G5: es también donde se rechaza una tienda suspendida (y desde PROD-23, una cerrada). El rechazo
// va aquí y no en StoreHostResolver a propósito: el resolver tiene que seguir devolviendo la tienda
// para poder decir *cuál* está suspendida. Filtrarla allí la volvería indistinguible de un dominio
// que no existe (400 "No se pudo determinar la tienda"), que es el mensaje equivocado y complica el
// diagnóstico.
@Component
public class TenantResolutionFilter extends OncePerRequestFilter {

    /**
     * PROD-23. Por donde vuelve un pago ya hecho: el retorno del navegador desde Transbank y los avisos de
     * MercadoPago y Stripe. Pasan aunque la tienda esté suspendida, para que un comprador que pagó justo antes de
     * la suspensión no se quede con el cargo y sin la orden. Solo POST (y GET en el retorno de Webpay) y solo
     * estas rutas exactas: crear un pago nuevo ({@code /webpay/create}, {@code /create-preference}...) sigue
     * bloqueado.
     */
    private static final String WEBPAY_RETURN = "/api/v1/webpay/return";
    private static final Set<String> PAYMENT_CALLBACKS = Set.of(
            WEBPAY_RETURN,
            "/api/v1/mercadopago/webhook",
            "/api/v1/stripe/webhook");

    private final StoreHostResolver storeHostResolver;

    public TenantResolutionFilter(StoreHostResolver storeHostResolver) {
        this.storeHostResolver = storeHostResolver;
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response, @NonNull FilterChain filterChain)
            throws ServletException, IOException {
        try {
            Optional<Store> store = storeHostResolver.resolve(request.getHeader("Host"));
            store.ifPresent(TenantContext::set);

            if (store.isEmpty() && isStoreRoute(request)) {
                rejectUnknownHost(response);
                return;
            }

            if (store.isPresent() && !store.get().isActive() && !isPlatformRoute(request)
                    && !(store.get().isSuspended() && isPaymentCallback(request))) {
                reject(response, store.get());
                return;
            }

            if (store.isPresent() && isStoreRoute(request)) {
                BillingState billing = StoreEntitlementService.effective(store.get(), Instant.now());
                String blocked = billingBlock(request, billing);
                if (blocked != null) {
                    rejectBilling(response, billing, blocked);
                    return;
                }
            }

            filterChain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }

    // /api/platform/** es por donde el operador reactiva la tienda, así que no puede quedar del lado
    // bloqueado. Decisión explícita: todo lo demás sí se bloquea, incluido el panel de administración
    // de esa tienda. Dejar entrar al comerciante a ver por qué está suspendido necesitaría una
    // pantalla de facturación que hoy no existe.
    private static boolean isPlatformRoute(HttpServletRequest request) {
        return request.getRequestURI().startsWith("/api/platform/");
    }

    // PROD-23. Una tienda cerrada no recibe ni esto: ya no tiene credenciales de pasarela con las que
    // confirmar nada, y el cierre exige que no quede ningún pago pendiente.
    private static boolean isPaymentCallback(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if ("POST".equals(request.getMethod())) {
            return PAYMENT_CALLBACKS.contains(uri);
        }
        // GAP-19. El retorno de Webpay también llega por GET: es como vuelve el ambiente real de Transbank.
        return "GET".equals(request.getMethod()) && WEBPAY_RETURN.equals(uri);
    }

    // IMP-05. Las rutas que solo existen dentro de una tienda: la vitrina, el panel y la cuenta del comprador.
    // Con un Host que no es de ninguna tienda (un subdominio inexistente del comodín, un dominio que nginx deja
    // pasar por error) responden 404 de inmediato, igual que si la tienda no existiera, en vez de llegar al
    // controlador y fallar con el 400 de TenantContext.requireCurrent() o, peor, con lo que haga una ruta que
    // no lo llama. Es una lista de las que sí, no de las que no: una ruta nueva fuera de estos prefijos sigue
    // como antes. Fuera quedan las que no tienen tienda por Host: /api/platform (la crea), /api/sync y
    // /api/webhooks/pos (la resuelven por empresa), /actuator, swagger y /uploads.
    private static final List<String> STORE_ROUTE_PREFIXES = List.of("/api/v1/", "/api/admin/", "/api/customer/");

    // El catálogo de regiones y comunas es igual para todas las tiendas (PublicGeoController).
    private static final String GLOBAL_GEO_PREFIX = "/api/v1/geo/";

    private static boolean isStoreRoute(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return STORE_ROUTE_PREFIXES.stream().anyMatch(uri::startsWith) && !uri.startsWith(GLOBAL_GEO_PREFIX);
    }

    // F3 (contrato v2 §11, plan §5.1). El derecho de uso por cobro, que AlfozAPI firma; se combina con status (la
    // suspensión del operador, arriba) y gana el más restrictivo, porque ese se revisa primero.
    //  - AVISO: nada se bloquea (la franja la pone el panel).
    //  - RESTRINGIDA: la vitrina sigue vendiendo; el panel queda en lectura, salvo los pedidos (despachar lo que se
    //    sigue vendiendo, cancelar, reembolsar).
    //  - SUSPENDIDA / BAJA: la vitrina y la cuenta del comprador responden 503 con Retry-After (los buscadores no
    //    desindexan por una caída corta); el panel solo deja ver la suscripción, leer pedidos y reembolsar.
    // Siempre pasan: el login y la recuperación del panel, la pantalla de suscripción y los retornos de pago de
    // compras ya hechas (PROD-23).
    static final String BILLING_PATH = "/api/admin/billing";
    private static final String ADMIN_AUTH_PREFIX = "/api/admin/auth/";
    private static final String ADMIN_ORDERS_PREFIX = "/api/admin/orders";
    private static final Pattern REFUND = Pattern.compile("^/api/admin/orders/\\d+/(refund|refund/external|refunds/\\d+/resolve)$");

    /** El código del bloqueo, o null si la petición pasa. */
    static String billingBlock(HttpServletRequest request, BillingState billing) {
        if (billing == BillingState.ACTIVA || billing == BillingState.AVISO) {
            return null;
        }
        String uri = request.getRequestURI();
        String method = request.getMethod();
        boolean read = "GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method);
        if (uri.startsWith("/api/admin/")) {
            if (uri.startsWith(ADMIN_AUTH_PREFIX) || uri.equals(BILLING_PATH)) {
                return null;
            }
            if ("POST".equals(method) && REFUND.matcher(uri).matches()) {
                return null;
            }
            if (billing == BillingState.RESTRINGIDA) {
                return read || uri.startsWith(ADMIN_ORDERS_PREFIX + "/") ? null : "BILLING_RESTRICTED";
            }
            return read && (uri.equals(ADMIN_ORDERS_PREFIX) || uri.startsWith(ADMIN_ORDERS_PREFIX + "/"))
                    ? null : "BILLING_SUSPENDED";
        }
        if (!billing.storefrontOffline() || isPaymentCallback(request)) {
            return null;
        }
        return "STORE_UNAVAILABLE";
    }

    private static void rejectBilling(HttpServletResponse response, BillingState billing, String code)
            throws IOException {
        String message = switch (code) {
            case "BILLING_RESTRICTED" -> "La suscripción de la tienda está impaga: el panel queda en solo lectura "
                    + "hasta regularizar. Los pedidos se siguen atendiendo.";
            case "BILLING_SUSPENDED" -> billing == BillingState.BAJA
                    ? "La tienda está dada de baja. Revisa la pantalla de suscripción."
                    : "La tienda está suspendida por la suscripción. Revisa la pantalla de suscripción.";
            default -> "Tienda temporalmente no disponible";
        };
        if ("STORE_UNAVAILABLE".equals(code)) {
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            response.setHeader("Retry-After", "3600");
        } else {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        }
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"message\":\"" + message + "\",\"code\":\"" + code
                + "\",\"billingState\":\"" + billing.name() + "\"}");
    }

    private static void rejectUnknownHost(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"message\":\"Tienda no encontrada\"}");
    }

    private static void reject(HttpServletResponse response, Store store) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(store.isClosed()
                ? "{\"message\":\"Esta tienda está cerrada\"}"
                : "{\"message\":\"Esta tienda está suspendida\"}");
    }
}
