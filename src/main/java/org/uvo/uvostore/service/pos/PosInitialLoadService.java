package org.uvo.uvostore.service.pos;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.enums.ProductType;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.entity.pos.ProductSyncMapping;
import org.uvo.uvostore.entity.pos.enums.SyncDirection;
import org.uvo.uvostore.entity.pos.enums.SyncStatus;
import org.uvo.uvostore.security.TenantContext;
import org.uvo.uvostore.repository.ProductRepository;
import org.uvo.uvostore.repository.ProductSyncMappingRepository;
import org.uvo.uvostore.repository.ProductVariationRepository;
import org.uvo.uvostore.repository.ProductVariationSyncMappingRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Contrato v2 §10: la carga inicial que hace el asistente de FrontPOS mientras la conexión está en
 * {@code VINCULANDO}. Dos rutas firmadas con la llave POS→tienda:
 *
 * <ul>
 *   <li>{@link #catalogPage}: una página del catálogo de la tienda (productos simples y variantes, que para el POS
 *       son un Producto cada una), con el Producto del POS al que ya está vinculado, si lo está. Sin efectos.</li>
 *   <li>{@link #links}: vincula en bloque pares {@code client_ref ↔ product_id}. Con {@code dry_run} solo dice qué
 *       haría y qué choca. Sin él, aplica lo que no choca y devuelve lo mismo; un par que choca no detiene a los
 *       demás. Un vínculo nuevo no copia nada: el primer {@code product.state} de ese Producto trae los valores del
 *       POS (el mapeo nace sin versión, así que lo acepta).</li>
 * </ul>
 *
 * <p>{@code client_ref} es {@code uvostore:<tienda>:product:<id>} o {@code uvostore:<tienda>:variation:<id>}. Uno de
 * otra tienda se rechaza como desconocido.</p>
 */
@Service
public class PosInitialLoadService {

    public static final int MAX_LIMIT = 200;
    private static final Pattern CLIENT_REF = Pattern.compile("^uvostore:(\\d+):(product|variation):(\\d+)$");

    /** {@code barcode} va siempre nulo: la tienda no guarda códigos de barras, así que el cruce es por SKU. */
    public record Item(String clientRef, String type, String parentName, Map<String, String> attributes, String sku,
                       String barcode, String name, long price, int stock, Long linkedProductId) {
    }

    public record Page(List<Item> data, String nextCursor) {
    }

    public record Pair(String clientRef, Long productId) {
    }

    /** {@code status}: LINKED, WOULD_LINK, ALREADY_LINKED o CONFLICT (con el motivo). */
    public record PairResult(String clientRef, Long productId, String status, String message) {
    }

    private final JdbcTemplate jdbc;
    private final ProductRepository productRepository;
    private final ProductVariationRepository variationRepository;
    private final ProductSyncMappingRepository mappingRepository;
    private final ProductVariationSyncMappingRepository variantMappingRepository;
    private final PosVariantLinkService variantLinkService;

    public PosInitialLoadService(JdbcTemplate jdbc, ProductRepository productRepository,
                                 ProductVariationRepository variationRepository,
                                 ProductSyncMappingRepository mappingRepository,
                                 ProductVariationSyncMappingRepository variantMappingRepository,
                                 PosVariantLinkService variantLinkService) {
        this.jdbc = jdbc;
        this.productRepository = productRepository;
        this.variationRepository = variationRepository;
        this.mappingRepository = mappingRepository;
        this.variantMappingRepository = variantMappingRepository;
        this.variantLinkService = variantLinkService;
    }

    /**
     * Una página, ordenada por producto. El cursor es el id del último producto de la página anterior. Se cuentan
     * productos, no líneas: un producto con variantes trae todas las suyas en la misma página.
     */
    @Transactional(readOnly = true)
    public Page catalogPage(PosConnection connection, String cursor, Integer limit) {
        long storeId = connection.getStore().getId();
        long companyId = connection.getCompanyId();
        long after = 0;
        if (cursor != null && !cursor.isBlank()) {
            try {
                after = Long.parseLong(cursor.trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("cursor no válido");
            }
        }
        int n = limit == null ? MAX_LIMIT : Math.max(1, Math.min(limit, MAX_LIMIT));

        List<Map<String, Object>> products = jdbc.queryForList("SELECT p.id, p.product_type, p.sku, p.name, p.price, "
                + "p.stock, m.external_id FROM products p LEFT JOIN product_sync_mapping m ON m.product_id = p.id "
                + "AND m.company_id = ? WHERE p.store_id = ? AND p.id > ? AND p.discontinued_at IS NULL "
                + "ORDER BY p.id LIMIT ?", companyId, storeId, after, n + 1);
        boolean more = products.size() > n;
        if (more) {
            products = products.subList(0, n);
        }

        List<Long> variableIds = products.stream().filter(p -> "VARIABLE".equals(p.get("product_type")))
                .map(p -> ((Number) p.get("id")).longValue()).toList();
        Map<Long, List<Map<String, Object>>> variations = new HashMap<>();
        Map<Long, Map<String, String>> attributes = new HashMap<>();
        if (!variableIds.isEmpty()) {
            String in = String.join(",", variableIds.stream().map(String::valueOf).toList());
            jdbc.queryForList("SELECT v.id, v.product_id, v.sku, v.price, v.stock, vm.external_variant_id "
                            + "FROM product_variations v LEFT JOIN product_variation_sync_mapping vm "
                            + "ON vm.product_variation_id = v.id AND vm.company_id = ? WHERE v.product_id IN (" + in + ") "
                            + "ORDER BY v.product_id, v.id", companyId)
                    .forEach(v -> variations.computeIfAbsent(((Number) v.get("product_id")).longValue(),
                            k -> new ArrayList<>()).add(v));
            jdbc.query("SELECT pva.product_variation_id, a.name, av.value FROM product_variation_attributes pva "
                    + "JOIN attributes a ON a.id = pva.attribute_id JOIN attribute_values av ON av.id = pva.attribute_value_id "
                    + "JOIN product_variations v ON v.id = pva.product_variation_id WHERE v.product_id IN (" + in + ") "
                    + "ORDER BY pva.product_variation_id, a.name", (ResultSetExtractor<Void>) rs -> {
                        while (rs.next()) {
                            attributes.computeIfAbsent(rs.getLong(1), k -> new LinkedHashMap<>())
                                    .put(rs.getString(2), rs.getString(3));
                        }
                        return null;
                    });
        }

        List<Item> items = new ArrayList<>();
        for (Map<String, Object> p : products) {
            long id = ((Number) p.get("id")).longValue();
            String name = (String) p.get("name");
            if ("VARIABLE".equals(p.get("product_type"))) {
                for (Map<String, Object> v : variations.getOrDefault(id, List.of())) {
                    long variationId = ((Number) v.get("id")).longValue();
                    Map<String, String> attrs = attributes.getOrDefault(variationId, Map.of());
                    String variantName = attrs.isEmpty() ? name : name + " " + String.join(" ", attrs.values());
                    items.add(new Item(ref(storeId, "variation", variationId), "variation", name, attrs,
                            (String) v.get("sku"), null, variantName, amount(v.get("price")), intOf(v.get("stock")),
                            longOf(v.get("external_variant_id"))));
                }
            } else {
                items.add(new Item(ref(storeId, "product", id), "simple", null, null, (String) p.get("sku"), null,
                        name, amount(p.get("price")), intOf(p.get("stock")), longOf(p.get("external_id"))));
            }
        }
        String next = more && !products.isEmpty()
                ? String.valueOf(((Number) products.get(products.size() - 1).get("id")).longValue()) : null;
        return new Page(items, next);
    }

    /** Vincula o simula. Cada par se decide por separado; el resultado sale en el mismo orden. */
    @Transactional
    public List<PairResult> links(PosConnection connection, boolean dryRun, List<Pair> pairs) {
        if (pairs == null || pairs.isEmpty()) {
            throw new IllegalArgumentException("Faltan links");
        }
        if (pairs.size() > MAX_LIMIT) {
            throw new IllegalArgumentException("Hasta " + MAX_LIMIT + " links por pedido");
        }
        long storeId = connection.getStore().getId();
        long companyId = connection.getCompanyId();
        Set<String> refs = new HashSet<>();
        Set<Long> posIds = new HashSet<>();
        List<PairResult> results = new ArrayList<>();
        for (Pair pair : pairs) {
            String ref = pair.clientRef();
            Long posId = pair.productId();
            String problem = null;
            Matcher m = ref == null ? null : CLIENT_REF.matcher(ref);
            if (m == null || !m.matches() || Long.parseLong(m.group(1)) != storeId) {
                problem = "client_ref desconocido";
            } else if (posId == null || posId <= 0) {
                problem = "product_id no válido";
            } else if (!refs.add(ref) || !posIds.add(posId)) {
                problem = "Repetido en el pedido";
            }
            if (problem != null) {
                results.add(new PairResult(ref, posId, "CONFLICT", problem));
                continue;
            }
            results.add(link(connection, storeId, companyId, m.group(2), Long.parseLong(m.group(3)), ref, posId, dryRun));
        }
        return results;
    }

    /**
     * {@code product.state} con el {@code client_ref} de un producto propio que la tienda todavía no tiene vinculado
     * (§5.1): lo vincula en vez de crear otro. Si no se puede, no hace nada y el aviso sigue por el camino normal.
     */
    @Transactional
    public void linkOwnProduct(PosConnection connection, String clientRef, long posProductId) {
        Matcher m = CLIENT_REF.matcher(clientRef);
        long storeId = connection.getStore().getId();
        if (!m.matches() || Long.parseLong(m.group(1)) != storeId) {
            return;
        }
        link(connection, storeId, connection.getCompanyId(), m.group(2), Long.parseLong(m.group(3)), clientRef,
                posProductId, false);
    }

    private PairResult link(PosConnection connection, long storeId, long companyId, String type, long localId,
                            String ref, long posId, boolean dryRun) {
        if ("variation".equals(type)) {
            var variation = variationRepository.findById(localId)
                    .filter(v -> v.getProduct().getStore().getId().equals(storeId));
            if (variation.isEmpty()) {
                return new PairResult(ref, posId, "CONFLICT", "La variante no existe en la tienda");
            }
            var current = variantMappingRepository.findByVariationId(localId).stream().findFirst();
            if (current.isPresent()) {
                return current.get().getExternalVariantId().equals(posId)
                        ? new PairResult(ref, posId, "ALREADY_LINKED", null)
                        : new PairResult(ref, posId, "CONFLICT", "La variante ya está vinculada al Producto "
                        + current.get().getExternalVariantId() + " del POS");
            }
            String taken = takenBy(companyId, posId);
            if (taken != null) {
                return new PairResult(ref, posId, "CONFLICT", taken);
            }
            if (dryRun) {
                return new PairResult(ref, posId, "WOULD_LINK", null);
            }
            // Los choques ya se revisaron arriba: lo que falle aqui es un error de verdad y deshace el pedido entero.
            TenantContext.runWithin(connection.getStore(), () ->
                    variantLinkService.link(variation.get().getProduct().getId(), localId, posId));
            return new PairResult(ref, posId, "LINKED", null);
        }

        var product = productRepository.findById(localId).filter(p -> p.getStore().getId().equals(storeId));
        if (product.isEmpty()) {
            return new PairResult(ref, posId, "CONFLICT", "El producto no existe en la tienda");
        }
        if (product.get().getProductType() == ProductType.VARIABLE) {
            return new PairResult(ref, posId, "CONFLICT", "Es un producto con variantes: se vincula cada variante");
        }
        var current = mappingRepository.findByProductIdAndCompanyId(localId, companyId);
        if (current.isPresent()) {
            return posId == current.get().getExternalId()
                    ? new PairResult(ref, posId, "ALREADY_LINKED", null)
                    : new PairResult(ref, posId, "CONFLICT", "El producto ya está vinculado al Producto "
                    + current.get().getExternalId() + " del POS");
        }
        String taken = takenBy(companyId, posId);
        if (taken != null) {
            return new PairResult(ref, posId, "CONFLICT", taken);
        }
        if (dryRun) {
            return new PairResult(ref, posId, "WOULD_LINK", null);
        }
        productRepository.findByIdForUpdate(localId);
        jdbc.query("select pg_advisory_xact_lock(?, ?)", (ResultSetExtractor<Void>) rs -> null,
                PosVariantLinkService.LINK_LOCK_CLASS, Long.hashCode(companyId * 31 + posId));
        String again = takenBy(companyId, posId);
        if (again != null) {
            return new PairResult(ref, posId, "CONFLICT", again);
        }
        Product p = product.get();
        ProductSyncMapping mapping = new ProductSyncMapping();
        mapping.setProduct(p);
        mapping.setExternalId(posId);
        mapping.setExternalSku(p.getSku() == null ? "" : p.getSku());
        mapping.setCompanyId(companyId);
        mapping.setSyncStatus(SyncStatus.ACTIVE);
        mapping.setSyncDirection(SyncDirection.FROM_POS);
        mapping.setSyncStock(true);
        mapping.setSyncPrice(true);
        mapping.setSyncName(true);
        mapping.setSyncDescription(false);
        mapping.setLastSyncedAt(Instant.now());
        mappingRepository.save(mapping);
        return new PairResult(ref, posId, "LINKED", null);
    }

    /** Si ese Producto del POS ya es otra cosa en la tienda, el motivo; si está libre, null. */
    private String takenBy(long companyId, long posId) {
        if (mappingRepository.findByExternalIdAndCompanyId(posId, companyId).isPresent()) {
            return "El Producto " + posId + " del POS ya está vinculado a otro producto de la tienda";
        }
        if (variantMappingRepository.findByCompanyIdAndExternalId(companyId, posId).isPresent()) {
            return "El Producto " + posId + " del POS ya está vinculado a una variante de la tienda";
        }
        return null;
    }

    private static String ref(long storeId, String type, long id) {
        return "uvostore:" + storeId + ":" + type + ":" + id;
    }

    private static long amount(Object value) {
        return value == null ? 0 : ((Number) value).longValue();
    }

    private static int intOf(Object value) {
        return value == null ? 0 : ((Number) value).intValue();
    }

    private static Long longOf(Object value) {
        return value == null ? null : ((Number) value).longValue();
    }
}
