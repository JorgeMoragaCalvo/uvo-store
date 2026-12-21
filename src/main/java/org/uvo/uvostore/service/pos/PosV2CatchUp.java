package org.uvo.uvostore.service.pos;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.uvo.uvostore.entity.pos.PosCatalogCommand;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.repository.OutboxMessageRepository;
import org.uvo.uvostore.repository.PosCatalogCommandRepository;
import org.uvo.uvostore.repository.PosCategoryMappingRepository;
import org.uvo.uvostore.repository.PosConnectionRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * S9 (contrato v2 §5.3 y §6.6.1). La parte v2 de la conciliación, antes de comparar el catálogo:
 *
 * <ul>
 *   <li><b>Cambios del POS que no llegaron.</b> Lee {@code products/changes} y {@code categories/changes} desde la última
 *   versión que aplicó (V56) y pasa cada estado por el mismo camino que un {@code product.state}/{@code category.state}.
 *   La primera lectura (cursor null) recorre todo pero solo aplica a lo ya vinculado: no crea de golpe cada producto
 *   publicado del POS.</li>
 *   <li><b>Comandos de la tienda sin respuesta.</b> Un comando que sigue pendiente aquí cuya fila del outbox se rindió
 *   se consulta con {@code GET commands/{id}}: si el POS lo aplicó o lo rechazó, se cierra igual que con la respuesta,
 *   y la fila fallida queda resuelta. Si el POS no lo recibió, queda en «Envíos fallidos» para reintentarlo.</li>
 * </ul>
 */
@Service
public class PosV2CatchUp {

    private static final Logger LOG = LoggerFactory.getLogger(PosV2CatchUp.class);
    static final String READ_SCOPE = "catalog:read";
    private static final int PAGE = 200;
    /** Un tope por pasada, para que un catálogo enorme no deje la conciliación colgada; la siguiente sigue. */
    private static final int MAX_PAGES = 50;

    public record Result(int productsApplied, int categoriesApplied, int commandsResolved, List<String> errors) {
    }

    private final PosClient posClient;
    private final PosCatalogStateService stateService;
    private final PosProductResolver resolver;
    private final PosCategoryMappingRepository categoryMappings;
    private final PosConnectionRepository connections;
    private final PosCatalogCommandRepository commands;
    private final PosCatalogCommandService commandService;
    private final OutboxMessageRepository outbox;
    private final TransactionTemplate transactions;

    public PosV2CatchUp(PosClient posClient, PosCatalogStateService stateService, PosProductResolver resolver,
                        PosCategoryMappingRepository categoryMappings, PosConnectionRepository connections,
                        PosCatalogCommandRepository commands, PosCatalogCommandService commandService,
                        OutboxMessageRepository outbox, PlatformTransactionManager transactionManager) {
        this.posClient = posClient;
        this.stateService = stateService;
        this.resolver = resolver;
        this.categoryMappings = categoryMappings;
        this.connections = connections;
        this.commands = commands;
        this.commandService = commandService;
        this.outbox = outbox;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    public static boolean applies(PosConnection connection) {
        return PosClient.isV2(connection) && PosScopes.read(connection.getScopes()).contains(READ_SCOPE);
    }

    public Result run(PosConnection connection) {
        List<String> errors = new ArrayList<>();
        int products = catchUpProducts(connection, errors);
        int categories = catchUpCategories(connection, errors);
        int resolved = resolveStuckCommands(connection, errors);
        return new Result(products, categories, resolved, List.copyOf(errors));
    }

    // ------------------------------------------------------------------------------------- cambios del POS

    @SuppressWarnings("unchecked")
    private int catchUpProducts(PosConnection connection, List<String> errors) {
        Long cursor = connections.findById(connection.getId()).map(PosConnection::getProductsChangesAfter).orElse(null);
        boolean firstPass = cursor == null;
        long after = firstPass ? 0 : cursor;
        int applied = 0;
        for (int page = 0; page < MAX_PAGES; page++) {
            Map<String, Object> body = posClient.readChanges(connection, "products", after, PAGE);
            if (body == null || !(body.get("data") instanceof List<?> data)) {
                errors.add("No se pudieron leer los cambios de productos del POS");
                return applied;
            }
            for (Object entry : data) {
                if (!(entry instanceof Map<?, ?> raw)) {
                    continue;
                }
                Map<String, Object> state = (Map<String, Object>) raw;
                Long productId = PosCatalogSnapshot.asLong(state.get("product_id"));
                Long version = PosCatalogSnapshot.asLong(state.get("version"));
                if (productId == null || version == null) {
                    continue;
                }
                if (firstPass && resolver.resolve(connection.getCompanyId(), productId).isEmpty()) {
                    continue;
                }
                try {
                    PosCatalogStateService.Outcome outcome = stateService.applyProduct(connection, productState(state));
                    if (outcome.kind() == PosCatalogStateService.Kind.APPLIED) {
                        applied++;
                    }
                } catch (RuntimeException e) {
                    LOG.warn("Conciliación v2: el producto {} del POS no se pudo aplicar: {}", productId, e.getMessage());
                    errors.add("Producto " + productId + " del POS: " + e.getMessage());
                }
            }
            Long next = PosCatalogSnapshot.asLong(body.get("next_after_version"));
            if (next != null && next > after) {
                after = next;
                long saved = after;
                transactions.executeWithoutResult(s -> connections.findById(connection.getId())
                        .ifPresent(c -> c.setProductsChangesAfter(saved)));
            }
            if (!Boolean.TRUE.equals(body.get("has_more"))) {
                break;
            }
        }
        return applied;
    }

    @SuppressWarnings("unchecked")
    private int catchUpCategories(PosConnection connection, List<String> errors) {
        Long cursor = connections.findById(connection.getId()).map(PosConnection::getCategoriesChangesAfter).orElse(null);
        boolean firstPass = cursor == null;
        long after = firstPass ? 0 : cursor;
        int applied = 0;
        for (int page = 0; page < MAX_PAGES; page++) {
            Map<String, Object> body = posClient.readChanges(connection, "categories", after, PAGE);
            if (body == null || !(body.get("data") instanceof List<?> data)) {
                errors.add("No se pudieron leer los cambios de categorías del POS");
                return applied;
            }
            for (Object entry : data) {
                if (!(entry instanceof Map<?, ?> raw)) {
                    continue;
                }
                Map<String, Object> state = (Map<String, Object>) raw;
                Long categoryId = PosCatalogSnapshot.asLong(state.get("category_id"));
                Long version = PosCatalogSnapshot.asLong(state.get("version"));
                if (categoryId == null || version == null) {
                    continue;
                }
                if (firstPass && categoryMappings.findByCompanyIdAndExternalId(connection.getCompanyId(), categoryId)
                        .isEmpty()) {
                    continue;
                }
                try {
                    PosCatalogStateService.Outcome outcome = transactions.execute(s -> stateService.applyCategory(
                            connection, new PosCatalogStateService.CategoryState(categoryId, version,
                                    PosCatalogSnapshot.asText(state.get("name")),
                                    !Boolean.FALSE.equals(state.get("active")))));
                    if (outcome != null && outcome.kind() == PosCatalogStateService.Kind.APPLIED) {
                        applied++;
                    }
                } catch (RuntimeException e) {
                    errors.add("Categoría " + categoryId + " del POS: " + e.getMessage());
                }
            }
            Long next = PosCatalogSnapshot.asLong(body.get("next_after_version"));
            if (next != null && next > after) {
                after = next;
                long saved = after;
                transactions.executeWithoutResult(s -> connections.findById(connection.getId())
                        .ifPresent(c -> c.setCategoriesChangesAfter(saved)));
            }
            if (!Boolean.TRUE.equals(body.get("has_more"))) {
                break;
            }
        }
        return applied;
    }

    private static PosCatalogStateService.ProductState productState(Map<String, Object> s) {
        return new PosCatalogStateService.ProductState(PosCatalogSnapshot.asLong(s.get("product_id")),
                PosCatalogSnapshot.asLong(s.get("version")), PosCatalogSnapshot.asText(s.get("sku")),
                PosCatalogSnapshot.asText(s.get("barcode")), PosCatalogSnapshot.asText(s.get("name")),
                PosCatalogSnapshot.asLong(s.get("price")), Boolean.TRUE.equals(s.get("tax_exempt")),
                PosCatalogSnapshot.asText(s.get("kind")), PosCatalogSnapshot.asLong(s.get("stock_web")),
                PosCatalogSnapshot.asLong(s.get("category_id")), !Boolean.FALSE.equals(s.get("active")),
                !Boolean.FALSE.equals(s.get("published")), PosCatalogSnapshot.asText(s.get("client_ref")));
    }

    // ------------------------------------------------------------------------------------- comandos sin respuesta

    @SuppressWarnings("unchecked")
    private int resolveStuckCommands(PosConnection connection, List<String> errors) {
        int resolved = 0;
        Long storeId = connection.getStore().getId();
        for (PosCatalogCommand command : commands.findStuckByCompanyId(connection.getCompanyId())) {
            Map<String, Object> answer = posClient.queryCommand(connection, command.getCommandId());
            if (answer == null) {
                errors.add("No se pudo consultar en el POS el comando " + command.getCommandId());
                continue;
            }
            String status = PosCatalogSnapshot.asText(answer.get("status"));
            String note;
            if ("APPLIED".equals(status)) {
                Map<String, Object> response = answer.get("response") instanceof Map<?, ?> r ? (Map<String, Object>) r
                        : Map.of();
                commandService.onApplied(command.getCommandId(), response);
                note = "el POS lo había aplicado";
            } else if ("REJECTED".equals(status)) {
                Map<String, Object> error = answer.get("error") instanceof Map<?, ?> e ? (Map<String, Object>) e
                        : Map.of();
                Map<String, Object> details = error.get("details") instanceof Map<?, ?> d ? (Map<String, Object>) d
                        : Map.of();
                String message = PosCatalogSnapshot.asText(error.get("message"));
                commandService.onRejected(command.getCommandId(), PosCatalogSnapshot.asText(error.get("code")), details,
                        message == null ? "El POS rechazó el cambio" : message);
                note = "el POS lo había rechazado";
            } else {
                // NOT_PROCESSED: el POS no lo recibió. Se queda en «Envíos fallidos» para reintentarlo.
                continue;
            }
            String detail = "Resuelta por la conciliación: " + note;
            transactions.executeWithoutResult(s -> outbox.findByStoreIdAndDedupKey(storeId,
                            PosCatalogCommandService.DEDUP_PREFIX + command.getCommandId())
                    .ifPresent(m -> outbox.resolveManually(m.getId(), detail, Instant.now())));
            resolved++;
            LOG.info("Conciliación v2: comando {} cerrado, {}", command.getCommandId(), note);
        }
        return resolved;
    }
}
