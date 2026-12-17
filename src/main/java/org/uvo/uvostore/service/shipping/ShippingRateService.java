package org.uvo.uvostore.service.shipping;

import org.uvo.uvostore.service.order.CartLineCommand;

import java.math.BigDecimal;
import java.util.List;

public interface ShippingRateService {
    /**
     * Una opción por método, los despachos antes que los retiros y, dentro de cada grupo, la más barata primero: la primera es
     * la que se aplica si el comprador no elige ({@link ShippingChoice}).
     */
    List<ShippingOption> getAvailableOptions(String region, String commune, BigDecimal orderAmount, BigDecimal totalWeight);
    BigDecimal calculateTotalWeight(List<CartLineCommand> lines);
}
