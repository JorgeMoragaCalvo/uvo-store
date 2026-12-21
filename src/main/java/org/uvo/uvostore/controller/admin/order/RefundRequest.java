package org.uvo.uvostore.controller.admin.order;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.uvo.uvostore.entity.order.OrderRefund;

import java.math.BigDecimal;
import java.util.List;

/**
 * G4. {@code amount} nulo significa "todo lo que quede por devolver", que es el reembolso total y el
 * caso normal; el panel no tiene que calcular el saldo ni acertar con él. El motivo es opcional aquí
 * y obligatorio en el reembolso externo, donde es lo único que explica un movimiento que este sistema
 * no puede verificar — esa comprobación vive en {@code RefundService}, no en la validación del DTO.
 */
public record RefundRequest(@Positive BigDecimal amount, String reason,
                            @Valid List<Line> lines, Boolean returnShipping, Boolean restock) {

    public RefundRequest(BigDecimal amount, String reason) {
        this(amount, reason, null, null, null);
    }

    /**
     * S7. Qué productos se devuelven: la línea de la orden y cuántas unidades. Con líneas o con {@code returnShipping}
     * el monto lo calcula el servidor (lo que pagó el comprador por eso, IVA incluido); {@code amount}, si viene,
     * tiene que coincidir. {@code restock}: la mercadería vuelve a bodega.
     */
    public record Line(@NotNull Long orderItemId, @Positive int quantity) {
    }

    List<OrderRefund.ReturnLine> returnLines() {
        return lines == null ? null : lines.stream().map(l -> new OrderRefund.ReturnLine(l.orderItemId(), l.quantity())).toList();
    }
}
