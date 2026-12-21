package org.uvo.uvostore.service.order;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.ProductVariation;
import org.uvo.uvostore.entity.catalog.ProductVariationAttribute;
import org.uvo.uvostore.entity.catalog.enums.ProductType;
import org.uvo.uvostore.entity.settings.Setting;
import org.uvo.uvostore.repository.ProductRepository;
import org.uvo.uvostore.repository.ProductVariationRepository;
import org.uvo.uvostore.repository.SettingRepository;
import org.uvo.uvostore.service.catalog.EffectivePrice;
import org.uvo.uvostore.security.TenantContext;
import org.uvo.uvostore.service.catalog.FileStorageService;
import org.uvo.uvostore.service.pos.PosSaleCoverage;
import org.uvo.uvostore.service.settings.SettingValues;
import org.uvo.uvostore.service.shipping.DeliveryCalendar;
import org.uvo.uvostore.service.shipping.ShippingOption;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class CartServiceImpl implements CartService {

    private final ProductRepository productRepository;
    private final ProductVariationRepository variationRepository;
    private final CartPricingService cartPricingService;
    private final SettingRepository settingRepository;
    private final FileStorageService fileStorageService;
    private final PosSaleCoverage posSaleCoverage;
    private final DeliveryCalendar deliveryCalendar;

    public CartServiceImpl(ProductRepository productRepository, ProductVariationRepository variationRepository,
                            CartPricingService cartPricingService, SettingRepository settingRepository,
                            FileStorageService fileStorageService, PosSaleCoverage posSaleCoverage,
                            DeliveryCalendar deliveryCalendar) {
        this.productRepository = productRepository;
        this.variationRepository = variationRepository;
        this.cartPricingService = cartPricingService;
        this.settingRepository = settingRepository;
        this.fileStorageService = fileStorageService;
        this.posSaleCoverage = posSaleCoverage;
        this.deliveryCalendar = deliveryCalendar;
    }

    @Override
    @Transactional(readOnly = true)
    public CartValidationResult validateItems(List<CartItemCommand> items) {
        Long storeId = TenantContext.requireStoreId();
        List<CartValidatedItemDto> validated = new ArrayList<>();
        Map<String, String> errors = new HashMap<>();

        // F10: el stock se compara contra la cantidad TOTAL pedida de cada SKU, no contra la de cada
        // línea por separado. Dos líneas de cantidad 1 del mismo producto con stock 1 pasaban las dos,
        // y al confirmar el pago una de las dos no se podía descontar — con la orden ya cobrada. No
        // hace falta ninguna concurrencia para llegar ahí: basta mandar el mismo id dos veces.
        Map<String, Integer> requestedByKey = new HashMap<>();
        for (CartItemCommand item : items) {
            requestedByKey.merge(item.type() + ":" + item.id(), item.quantity(), Integer::sum);
        }

        for (int index = 0; index < items.size(); index++) {
            CartItemCommand item = items.get(index);
            String key = "items." + index;
            // La cantidad que de verdad hay que poder servir de este SKU, sumando líneas repetidas.
            int requested = requestedByKey.get(item.type() + ":" + item.id());

            if ("variation".equals(item.type())) {
                variationRepository.findById(item.id())
                        .filter(v -> v.getStore().getId().equals(storeId))
                        .ifPresentOrElse(variation -> {
                    if (!variation.isActive() || !variation.getProduct().isActive()) {
                        errors.put(key, "Producto no disponible");
                    } else if (variation.getStock() < requested) {
                        errors.put(key, insufficientStock(variation.getStock()));
                    } else {
                        String image = variation.getImage() != null ? fileStorageService.publicUrl(variation.getImage())
                                : featuredImage(variation.getProduct());
                        validated.add(new CartValidatedItemDto(
                                variation.getId(), "variation", variation.getProduct().getName(),
                                attributesOf(variation), variation.getPrice(), variation.getStock(),
                                image, variation.getStock()));
                    }
                }, () -> errors.put(key, "Variación no encontrada"));
            } else {
                productRepository.findById(item.id())
                        .filter(p -> p.getStore().getId().equals(storeId))
                        .ifPresentOrElse(product -> {
                    if (!product.isActive()) {
                        errors.put(key, "Producto no disponible");
                    } else if (product.getProductType() != ProductType.SIMPLE) {
                        // F09: la ficha padre de un producto variable no es comprable. Su precio es el
                        // de la variación más barata (recalculateParentAggregate) —o 0 mientras no tenga
                        // ninguna— y la línea no dice talla ni color, así que el pedido nace sin poder
                        // cumplirse. Y como el padre lleva manageStock=false para siempre, la
                        // comprobación de stock de la línea siguiente se salta entera: sin esto se puede
                        // pedir cualquier cantidad de algo que no hay. La UI guía bien; esto cierra la
                        // petición directa a la API.
                        errors.put(key, "Elige una variante de este producto");
                    } else if (product.isManageStock() && product.getStock() < requested) {
                        errors.put(key, insufficientStock(product.getStock()));
                    } else {
                        // F11: el precio vigente, la misma función que el catálogo y el cálculo. Este es
                        // el que el carrito del storefront pinta por línea.
                        validated.add(new CartValidatedItemDto(
                                product.getId(), "product", product.getName(), null, EffectivePrice.of(product),
                                product.getStock(), featuredImage(product),
                                product.isManageStock() ? product.getStock() : 999));
                    }
                }, () -> errors.put(key, "Producto no encontrado"));
            }
        }

        // GAP-06. Con el POS activo, una orden es de una sola empresa y no lleva productos sin mapeo. Va aquí para
        // que el carrito lo muestre antes de pagar, en la misma línea que el stock; putIfAbsent porque el problema
        // de stock de una línea, o que no exista, se explica primero.
        posSaleCoverage.lineErrors(TenantContext.requireCurrent(), toLines(items)).forEach(errors::putIfAbsent);

        return new CartValidationResult(errors.isEmpty(), validated, errors);
    }

    @Override
    @Transactional(readOnly = true)
    public CartCalculationResult calculate(List<CartItemCommand> items, String region, String commune, String couponCode,
                                           Long shippingMethodId) {
        List<CartLineCommand> lines = toLines(items);

        // F05: cotización pública, sin cliente. Aquí no hay email —el checkout es quien identifica al
        // comprador— así que se muestra el mejor precio posible; si el cupón resulta no aplicarle a
        // quien acabe comprando, el checkout lo rechaza explicándolo en vez de cobrar otra cosa.
        CartTotals totals = cartPricingService.price(lines, couponCode, region, commune, null, shippingMethodId);

        Long storeId = TenantContext.requireStoreId();
        boolean pricesIncludeTax = settingRepository.findByStoreIdAndSettingKey(storeId, "prices_include_tax")
                .map(s -> Boolean.parseBoolean(s.getValue())).orElse(false);
        // F17: el mismo lector que el cálculo. Estas dos líneas eran new BigDecimal(valor) directo, así
        // que un ajuste con un espacio de más —o cualquier cosa que no fuera un número— convertía este
        // endpoint en un 400 con el mensaje interno de BigDecimal, mientras el checkout cobraba igual.
        BigDecimal taxRate = decimalSetting(storeId, "tax_rate", BigDecimal.valueOf(19));
        BigDecimal freeShippingThreshold = decimalSetting(storeId, "free_shipping_threshold", BigDecimal.ZERO);
        boolean shippingEnabled = settingRepository.findByStoreIdAndSettingKey(storeId, "shipping_enabled")
                .map(s -> Boolean.parseBoolean(s.getValue())).orElse(true);
        // V47. Los días que se pueden elegir en cada opción que pide el día, con una sola lectura de los días cerrados.
        List<ShippingOption> options = totals.shipping().options();
        Map<Long, List<LocalDate>> deliveryDates = deliveryCalendar.offeredByMethod(storeId,
                options.stream().map(ShippingOption::methodId).filter(Objects::nonNull).toList());

        return new CartCalculationResult(
                totals.subtotalWithoutTax(), totals.subtotalWithTax(), totals.shippingCost(), totals.taxAmount(),
                totals.discountAmount(), totals.total(), pricesIncludeTax, taxRate, freeShippingThreshold, shippingEnabled,
                totals.shippingAvailable(), totals.couponApplied(),
                options.stream().map(option -> ShippingOptionDto.of(option, deliveryDates.get(option.methodId()))).toList(),
                totals.shipping().applied() == null ? null : totals.shipping().applied().methodId(),
                totals.pickupOnlyProducts().stream().map(Product::getId).toList()
        );
    }

    private BigDecimal decimalSetting(Long storeId, String key, BigDecimal fallback) {
        return SettingValues.decimal(key,
                settingRepository.findByStoreIdAndSettingKey(storeId, key).map(Setting::getValue).orElse(null),
                fallback);
    }

    /**
     * Lo que se le dice al comprador que pidió más de lo que hay. Aquí sí va la cifra exacta: sin ella no sabe cuánto
     * pedir. Antes decía «Solo hay 1 disponibles» y «Solo hay 0 disponibles».
     */
    static String insufficientStock(int available) {
        if (available <= 0) {
            return "Producto agotado";
        }
        if (available == 1) {
            return "Stock insuficiente. Solo queda 1 disponible";
        }
        return "Stock insuficiente. Solo hay " + available + " disponibles";
    }

    private Map<String, String> attributesOf(ProductVariation variation) {
        Map<String, String> attributes = new HashMap<>();
        for (ProductVariationAttribute link : variation.getAttributeAssignments()) {
            attributes.put(link.getAttribute().getName(), link.getAttributeValue().getValue());
        }
        return attributes;
    }

    private String featuredImage(Product product) {
        return product.getProductImages().stream()
                .filter(img -> img.isFeatured())
                .findFirst()
                .or(() -> product.getProductImages().stream().findFirst())
                .map(img -> fileStorageService.publicUrl(img.getImagePath()))
                .orElse(null);
    }

    private static List<CartLineCommand> toLines(List<CartItemCommand> items) {
        return items.stream()
                .map(item -> "variation".equals(item.type())
                        ? new CartLineCommand(null, item.id(), item.quantity())
                        : new CartLineCommand(item.id(), null, item.quantity()))
                .toList();
    }
}
