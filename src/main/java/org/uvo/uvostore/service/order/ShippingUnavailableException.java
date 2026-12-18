package org.uvo.uvostore.service.order;

// A7: the checkout used to accept any address and quietly price shipping at zero when no zone
// matched — the merchant absorbed the cost on every order without ever being told. Refusing is the
// honest answer: an order that can't be dispatched shouldn't be created.
//
// Enforced server-side, not just by hiding the button: the storefront now picks region and commune
// from the store's actual coverage, but a client calling the API directly would otherwise still be
// able to create free-shipping orders.
//
// Sibling of OutOfStockException (C5) and answered the same way: 409, because nothing is wrong with
// the request — the store simply doesn't deliver there.
public class ShippingUnavailableException extends RuntimeException {

    public ShippingUnavailableException(String region, String commune) {
        super("No hay envío disponible para " + describe(region, commune)
                + ". Elige otra dirección o contáctanos.");
    }

    private ShippingUnavailableException(String message) {
        super(message);
    }

    /** Etapa 5 por rubro. El envío elegido se desactivó, o dejó de servir para este carrito, antes de confirmar. */
    public static ShippingUnavailableException chosenOptionGone() {
        return new ShippingUnavailableException(
                "El envío que elegiste ya no está disponible. Revisa cómo quieres recibir tu pedido y confirma de nuevo.");
    }

    /** Etapa 5 por rubro. Hay un producto que no se despacha, y la tienda no tiene retiro para esa dirección. */
    public static ShippingUnavailableException noPickup(String productName, String region, String commune) {
        return new ShippingUnavailableException("«" + productName + "» solo se retira en tienda, y no hay retiro disponible para "
                + describe(region, commune) + ". Quítalo del carrito o elige otra dirección.");
    }

    /** V47. El día elegido ya no se ofrece: pasó la hora de corte, o el comerciante cerró ese día o cambió su calendario. */
    public static ShippingUnavailableException deliveryDateGone() {
        return new ShippingUnavailableException(
                "El día que elegiste ya no está disponible. Elige otro y confirma de nuevo.");
    }

    /** V47. El método pide el día y no queda ninguno para elegir. */
    public static ShippingUnavailableException noDeliveryDates(String methodName) {
        return new ShippingUnavailableException("«" + methodName + "» no tiene días disponibles por ahora. Elige otra forma de "
                + "recibir tu pedido.");
    }

    private static String describe(String region, String commune) {
        if (commune != null && !commune.isBlank()) {
            return commune + (region != null && !region.isBlank() ? ", " + region : "");
        }
        return region != null && !region.isBlank() ? region : "la dirección indicada";
    }
}
