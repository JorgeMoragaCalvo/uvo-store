package org.uvo.uvostore.service.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentry.Sentry;
import io.sentry.SentryLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.entity.pos.enums.PosLinkState;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.PosConnectionRepository;
import org.uvo.uvostore.repository.StoreRepository;
import org.uvo.uvostore.service.AdvisoryLock;
import org.uvo.uvostore.service.BusinessException;
import org.uvo.uvostore.service.pos.PosClient;
import org.uvo.uvostore.service.pos.PosIntegrationPolicy;

import java.time.Instant;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * F3, contrato v2 §11: la consulta del derecho de uso. Al arrancar y cada 15 minutos, cada tienda con una conexión POS
 * del contrato 2 le pide a AlfozAPI su derecho ({@code GET …/entitlement}) y lo aplica como si hubiera llegado por
 * empuje. Es lo que renueva el vencimiento: el empuje solo llega cuando el estado cambia.
 *
 * <p>Corre solo con {@code POS_ENABLED} y con la llave pública configurada. Un fallo no cambia nada: la tienda sigue
 * con el último derecho válido. Cuando ese derecho lleva 72 h vencido, la tienda pasa a {@code RESTRINGIDA} (lo hace
 * {@link StoreEntitlementService#effective}, no este job) y aquí se avisa a operaciones una vez por tienda.</p>
 */
@Component
public class StoreEntitlementPullJob {

    private static final Logger log = LoggerFactory.getLogger(StoreEntitlementPullJob.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    static final long LOCK_KEY = 7_312_025_008L;

    private final PosIntegrationPolicy posPolicy;
    private final StoreEntitlementService entitlements;
    private final PosConnectionRepository connections;
    private final StoreRepository stores;
    private final PosClient posClient;
    private final AdvisoryLock advisoryLock;
    private final boolean enabled;
    /** Las tiendas de las que ya se avisó que llevan 72 h sin derecho vigente, para no repetir el aviso. */
    private final Set<Long> warnedStale = ConcurrentHashMap.newKeySet();

    public StoreEntitlementPullJob(PosIntegrationPolicy posPolicy, StoreEntitlementService entitlements,
                                   PosConnectionRepository connections, StoreRepository stores, PosClient posClient,
                                   AdvisoryLock advisoryLock,
                                   @Value("${app.pos.entitlement.pull.enabled:true}") boolean enabled) {
        this.posPolicy = posPolicy;
        this.entitlements = entitlements;
        this.connections = connections;
        this.stores = stores;
        this.posClient = posClient;
        this.advisoryLock = advisoryLock;
        this.enabled = enabled;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        run();
    }

    @Scheduled(fixedDelayString = "${app.pos.entitlement.pull.interval-ms:900000}",
            initialDelayString = "${app.pos.entitlement.pull.interval-ms:900000}")
    public void scheduled() {
        run();
    }

    void run() {
        if (!enabled || !posPolicy.isEnabled() || !entitlements.configured()) {
            return;
        }
        advisoryLock.runExclusively(LOCK_KEY, "consulta del derecho de uso", this::pullAll);
    }

    /** Todas las conexiones activas del contrato 2. Devuelve cuántas tiendas aplicaron algo nuevo. */
    public int pullAll() {
        int applied = 0;
        for (PosConnection c : connections.findAllActive()) {
            if (c.getLinkState() == null || c.getLinkState() == PosLinkState.REVOCADA) {
                continue;
            }
            try {
                if (pull(c)) {
                    applied++;
                }
            } catch (RuntimeException e) {
                log.error("Derecho de uso de la tienda {}: falló la consulta", c.getStore().getId(), e);
            }
            warnIfStale(c.getStore().getId());
        }
        return applied;
    }

    boolean pull(PosConnection c) {
        long storeId = c.getStore().getId();
        PosClient.EntitlementFetch fetch = posClient.fetchEntitlement(c);
        if (!fetch.ok()) {
            log.warn("Derecho de uso de la tienda {}: AlfozAPI no lo entregó ({}); sigue el último válido",
                    storeId, fetch.error());
            return false;
        }
        String token;
        try {
            JsonNode body = MAPPER.readTree(fetch.body());
            token = body.path("token").isTextual() ? body.path("token").asText() : null;
        } catch (Exception e) {
            token = null;
        }
        if (token == null) {
            log.warn("Derecho de uso de la tienda {}: la respuesta no trae token", storeId);
            return false;
        }
        try {
            return entitlements.apply(storeId, token, StoreEntitlementService.Source.PULL).applied();
        } catch (BusinessException e) {
            log.warn("Derecho de uso de la tienda {} rechazado: {}", storeId, e.getMessage());
            Sentry.captureMessage("Derecho de uso rechazado en la tienda " + storeId + ": " + e.getMessage(),
                    SentryLevel.WARNING);
            return false;
        }
    }

    private void warnIfStale(long storeId) {
        Store store = stores.findById(storeId).orElse(null);
        if (store == null) {
            return;
        }
        if (StoreEntitlementService.stale(store, Instant.now())) {
            if (warnedStale.add(storeId)) {
                log.error("Tienda {}: el derecho de uso lleva más de 72 h vencido (último vencía {}); queda RESTRINGIDA "
                        + "hasta que AlfozAPI vuelva a responder", storeId, store.getBillingTokenExpiresAt());
                Sentry.captureMessage("Tienda " + storeId + " restringida: sin derecho de uso vigente desde hace 72 h",
                        SentryLevel.ERROR);
            }
        } else {
            warnedStale.remove(storeId);
        }
    }
}
