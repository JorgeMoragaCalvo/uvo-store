package org.uvo.uvostore.service.pos;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.uvo.uvostore.entity.pos.PosCatalogCommand;
import org.uvo.uvostore.repository.OutboxMessageRepository;
import org.uvo.uvostore.repository.PosCatalogCommandRepository;
import org.uvo.uvostore.security.TenantContext;
import org.uvo.uvostore.service.outbox.OutboxDispatcher;

/**
 * F4 (S2, plan §3.2). El intento directo de los comandos pendientes de un producto, al terminar la petición del panel
 * que los creó: el administrador ve «Guardado» sin esperar al despachador. Si el POS no responde, la fila sigue en el
 * outbox y la retoma el despachador. Va aparte del servicio porque el despachador depende de los handlers, y estos del
 * servicio.
 *
 * <p>Se llama <b>fuera de toda transacción</b>, después del commit: el handler abre las suyas, cortas.
 */
@Component
public class PosCatalogCommandSender {

    private static final Logger log = LoggerFactory.getLogger(PosCatalogCommandSender.class);

    private final PosCatalogCommandRepository commands;
    private final OutboxMessageRepository outbox;
    private final OutboxDispatcher dispatcher;

    public PosCatalogCommandSender(PosCatalogCommandRepository commands, OutboxMessageRepository outbox,
                                   OutboxDispatcher dispatcher) {
        this.commands = commands;
        this.outbox = outbox;
        this.dispatcher = dispatcher;
    }

    /** S4. Lo mismo para el alta de una categoría. */
    public void attemptCategory(Long categoryId) {
        for (PosCatalogCommand command : commands.findByCategoryIdAndStatusInOrderByIdDesc(categoryId,
                List.of(PosCatalogCommand.Status.PENDING))) {
            try {
                outbox.findByStoreIdAndDedupKey(TenantContext.requireStoreId(),
                                PosCatalogCommandService.DEDUP_PREFIX + command.getCommandId())
                        .ifPresent(message -> dispatcher.deliverNow(message.getId()));
            } catch (RuntimeException e) {
                log.warn("El intento directo del comando {} falló: {}", command.getCommandId(), e.getMessage());
            }
        }
    }

    public void attemptPending(Long productId) {
        // Hasta dos vueltas: un conflicto que se funde solo deja un comando nuevo, que también se intenta ya.
        for (int round = 0; round < 2; round++) {
            List<PosCatalogCommand> pending = commands.findByProductIdAndStatusInOrderByIdDesc(productId,
                    List.of(PosCatalogCommand.Status.PENDING));
            if (pending.isEmpty()) {
                return;
            }
            for (PosCatalogCommand command : pending) {
                try {
                    outbox.findByStoreIdAndDedupKey(TenantContext.requireStoreId(),
                                    PosCatalogCommandService.DEDUP_PREFIX + command.getCommandId())
                            .ifPresent(message -> dispatcher.deliverNow(message.getId()));
                } catch (RuntimeException e) {
                    // El despachador lo retoma: el panel ya guardó y el comando sigue en el outbox.
                    log.warn("El intento directo del comando {} falló: {}", command.getCommandId(), e.getMessage());
                }
            }
        }
    }
}
