package org.uvo.uvostore.service.outbox;

import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.uvo.uvostore.entity.outbox.OutboxMessage;
import org.uvo.uvostore.entity.outbox.enums.OutboxType;
import org.uvo.uvostore.entity.pos.PosCatalogCommand;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.entity.pos.enums.PosLinkState;
import org.uvo.uvostore.repository.PosCatalogCommandRepository;
import org.uvo.uvostore.repository.PosConnectionRepository;
import org.uvo.uvostore.service.pos.PosCatalogCommandService;
import org.uvo.uvostore.service.pos.PosClient;
import org.uvo.uvostore.service.pos.PosCommandResponse;

/**
 * F4 (S2, S4, S6). Entrega una fila {@code POS_CATALOG_COMMAND}: una edición, un alta de producto o de categoría, o un
 * ajuste de stock (contrato v2 §6 y §7), con los bytes que se fijaron al encolarla.
 *
 * <p>AlfozAPI guarda cada {@code command_id}, así que lo que no se sabe si llegó se reintenta: un reenvío responde lo
 * mismo sin aplicarlo dos veces. Un rechazo queda en el producto y en «Envíos fallidos»; un conflicto se funde en
 * {@link PosCatalogCommandService#onConflict} y la fila se da por entregada (la respuesta llegó).
 */
@Component
public class PosCatalogCommandHandler implements OutboxHandler {

    record Delivery(PosConnection connection, PosCatalogCommand command) {
    }

    private final PosCatalogCommandRepository commands;
    private final PosConnectionRepository connections;
    private final PosClient posClient;
    private final PosCatalogCommandService commandService;
    private final TransactionTemplate readOnly;

    public PosCatalogCommandHandler(PosCatalogCommandRepository commands, PosConnectionRepository connections,
                                    PosClient posClient, PosCatalogCommandService commandService,
                                    PlatformTransactionManager transactionManager) {
        this.commands = commands;
        this.connections = connections;
        this.posClient = posClient;
        this.commandService = commandService;
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
    }

    @Override
    public OutboxType type() {
        return OutboxType.POS_CATALOG_COMMAND;
    }

    @Override
    public OutboxResult handle(OutboxMessage message) {
        String commandId = message.getDedupKey().substring("poscmd:".length());
        Delivery delivery = readOnly.execute(status -> {
            PosCatalogCommand command = commands.findByCommandId(commandId).orElse(null);
            PosConnection connection = connections.findByCompanyId(message.getCompanyId())
                    .filter(c -> c.getStore().getId().equals(message.getStore().getId()))
                    .orElse(null);
            if (command != null) {
                // Lo que route() lee fuera de la transacción.
                command.getKind();
                command.getExternalId();
            }
            return new Delivery(connection, command);
        });
        if (delivery.command() == null) {
            return OutboxResult.skipped("El comando ya no existe (se borró el producto)");
        }
        if (delivery.command().getStatus() != PosCatalogCommand.Status.PENDING) {
            return OutboxResult.skipped("El comando ya no está pendiente: " + delivery.command().getStatus());
        }
        PosConnection connection = delivery.connection();
        if (connection == null || connection.getLinkState() == PosLinkState.REVOCADA) {
            commandService.onRejected(commandId, "La conexión con UvoPOS ya no existe o fue revocada.");
            return OutboxResult.permanent("Conexión con UvoPOS revocada o inexistente");
        }
        String[] route = PosCatalogCommandService.route(delivery.command());
        PosCommandResponse response = posClient.sendCatalogCommand(connection, route[0], route[1], commandId,
                message.getPayload());
        return switch (response.outcome()) {
            case APPLIED -> {
                commandService.onApplied(commandId, response.data());
                yield OutboxResult.delivered(response.data());
            }
            case CONFLICT -> {
                Optional<PosCatalogCommand> resent = commandService.onConflict(commandId, response.details());
                yield OutboxResult.delivered(resent.isPresent()
                        ? java.util.Map.of("resent", resent.get().getCommandId())
                        : java.util.Map.of("conflict", true));
            }
            case REJECTED -> commandService.onRejected(commandId, response.code(), response.details(), response.describe())
                    // Una creación que ya existía en el POS: quedó vinculada, la respuesta llegó.
                    ? OutboxResult.delivered(java.util.Map.of("linked", true))
                    : OutboxResult.permanent(response.describe());
            case RETRY -> OutboxResult.retryable(response.describe(), response.retryAfter());
        };
    }

    /** Un comando huérfano en vuelo se reenvía: el POS lo deduplica por {@code command_id}. */
    @Override
    public OutboxResult resolveUncertain(OutboxMessage message, String detail) {
        return OutboxResult.retryable(detail);
    }
}
