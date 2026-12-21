package org.uvo.uvostore.service.outbox;

import jakarta.mail.SendFailedException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailParseException;
import org.springframework.mail.MailSendException;
import org.uvo.uvostore.entity.common.Address;
import org.uvo.uvostore.entity.customer.Customer;
import org.uvo.uvostore.entity.customer.enums.AccountStatus;
import org.uvo.uvostore.entity.order.Order;
import org.uvo.uvostore.entity.order.enums.OrderStatus;
import org.uvo.uvostore.entity.order.enums.PaymentStatus;
import org.uvo.uvostore.entity.outbox.OutboxMessage;
import org.uvo.uvostore.entity.outbox.enums.OutboxType;
import org.uvo.uvostore.entity.shipping.ShippingMethod;
import org.uvo.uvostore.entity.shipping.enums.ShippingMethodType;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.OrderRepository;
import org.uvo.uvostore.service.customer.CustomerAccountsPolicy;
import org.uvo.uvostore.service.mail.StoreMailer;
import org.uvo.uvostore.service.url.StorePublicUrlResolver;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * PROD-13b. Los tres correos de una orden, entregados desde el outbox: cuándo salen, cuándo ya no tienen
 * sentido y cómo se clasifica un fallo del SMTP. Unitario: lo que se decide aquí no necesita base de datos.
 */
class OrderEmailHandlersTest {

    private final OrderRepository orderRepository = mock(OrderRepository.class);
    private final StoreMailer storeMailer = mock(StoreMailer.class);
    private final StorePublicUrlResolver publicUrls = mock(StorePublicUrlResolver.class);
    private final org.uvo.uvostore.repository.BankTransferSettingsRepository bankTransfers =
            mock(org.uvo.uvostore.repository.BankTransferSettingsRepository.class);

    @Test
    @DisplayName("El acuse de recibo sale mientras el pago está pendiente")
    void thePlacedEmailGoesOutWhilePending() {
        Order order = order(PaymentStatus.PENDING, OrderStatus.PENDING);
        when(storeMailer.deliver(any(), any())).thenReturn(StoreMailer.Result.sent());

        OutboxResult result = placedHandler(true).handle(row(order, OutboxType.ORDER_PLACED_EMAIL));

        assertThat(result.outcome()).isEqualTo(OutboxResult.Outcome.DELIVERED);
        // V56: por el servicio de correo de la tienda de la orden, no por el SMTP de la plataforma.
        verify(storeMailer).deliver(eq(1L), argThat(d -> d.to().equals("comprador@test.local")
                && d.subject().equals("Recibimos tu pedido ORD-MAIL")));
    }

    @Test
    @DisplayName("Si la orden ya se pagó cuando toca enviarlo, el acuse sobra y no sale")
    void thePlacedEmailIsSkippedOnceTheOrderIsPaid() {
        // Si saliera después de la confirmación, le diría "te confirmaremos la compra" a quien ya recibió
        // las gracias por ella.
        Order order = order(PaymentStatus.PAID, OrderStatus.PROCESSING);

        OutboxResult result = placedHandler(true).handle(row(order, OutboxType.ORDER_PLACED_EMAIL));

        assertThat(result.outcome()).isEqualTo(OutboxResult.Outcome.SKIPPED);
        verifyNoInteractions(storeMailer);
    }

    @Test
    @DisplayName("No se dan las gracias por una compra que se canceló antes de enviar el correo")
    void theConfirmationIsSkippedForACancelledOrder() {
        Order order = order(PaymentStatus.PAID, OrderStatus.CANCELLED);
        OrderConfirmationEmailHandler handler = new OrderConfirmationEmailHandler(composer(true), storeMailer);

        OutboxResult result = handler.handle(row(order, OutboxType.ORDER_CONFIRMATION_EMAIL));

        assertThat(result.outcome()).isEqualTo(OutboxResult.Outcome.SKIPPED);
        verifyNoInteractions(storeMailer);
    }

    @Test
    @DisplayName("V56: una tienda sin servicio de correo omite el correo, con el motivo")
    void withoutAStoreMailServiceTheEmailIsSkipped() {
        Order order = order(PaymentStatus.PENDING, OrderStatus.PENDING);
        when(storeMailer.deliver(any(), any())).thenReturn(StoreMailer.Result.skipped(StoreMailer.NOT_CONFIGURED));

        OutboxResult result = placedHandler(true).handle(row(order, OutboxType.ORDER_PLACED_EMAIL));

        assertThat(result.outcome()).isEqualTo(OutboxResult.Outcome.SKIPPED);
        assertThat(result.detail()).isEqualTo(StoreMailer.NOT_CONFIGURED);
    }

    @Test
    @DisplayName("V56: si la tienda eligió enviar y su servicio no lo permite (sin plan, sin cuota), queda fallido")
    void anUnavailableStoreServiceFailsTheEmail() {
        Order order = order(PaymentStatus.PENDING, OrderStatus.PENDING);
        when(storeMailer.deliver(any(), any())).thenReturn(StoreMailer.Result.unavailable("Se agotó la cuota"));

        OutboxResult result = placedHandler(true).handle(row(order, OutboxType.ORDER_PLACED_EMAIL));

        assertThat(result.outcome()).isEqualTo(OutboxResult.Outcome.PERMANENT);
        assertThat(result.detail()).isEqualTo("Se agotó la cuota");
    }

    @Test
    @DisplayName("Un SMTP caído o que rechaza la autenticación se reintenta")
    void aTransientSmtpFailureIsRetried() {
        Order order = order(PaymentStatus.PENDING, OrderStatus.PENDING);
        when(storeMailer.deliver(any(), any()))
                .thenThrow(new MailSendException("Connection refused"))
                .thenThrow(new MailAuthenticationException("535 Authentication failed"));

        assertThat(placedHandler(true).handle(row(order, OutboxType.ORDER_PLACED_EMAIL)).outcome())
                .isEqualTo(OutboxResult.Outcome.RETRYABLE);
        assertThat(placedHandler(true).handle(row(order, OutboxType.ORDER_PLACED_EMAIL)).outcome())
                .isEqualTo(OutboxResult.Outcome.RETRYABLE);
    }

    @Test
    @DisplayName("Una dirección que el servidor rechaza, o un mensaje mal formado, no se reintentan")
    void aRejectedAddressOrMalformedMessageFailsAtOnce() {
        Order order = order(PaymentStatus.PENDING, OrderStatus.PENDING);
        when(storeMailer.deliver(any(), any()))
                .thenThrow(new MailSendException(Map.of("mensaje", new SendFailedException("Invalid Addresses"))))
                .thenThrow(new MailParseException("dirección ilegible"));

        assertThat(placedHandler(true).handle(row(order, OutboxType.ORDER_PLACED_EMAIL)).outcome())
                .isEqualTo(OutboxResult.Outcome.PERMANENT);
        assertThat(placedHandler(true).handle(row(order, OutboxType.ORDER_PLACED_EMAIL)).outcome())
                .isEqualTo(OutboxResult.Outcome.PERMANENT);
    }

    @Test
    @DisplayName("PROD-07: con las cuentas apagadas no sale la invitación, aunque estuviera encolada")
    void noInvitationWhileAccountsAreDisabled() {
        // El caso que importa es el de la fila vieja: un cliente con token y sin contraseña, que pasa las
        // tres condiciones del guarda, encolado antes de apagar el interruptor. La bandera se mira también
        // al enviar, y antes de leer nada.
        Order order = order(PaymentStatus.PENDING, OrderStatus.PENDING);
        Customer customer = new Customer();
        customer.setId(7L);
        customer.setEmail("invitado@test.local");
        customer.setFirstName("Invitado");
        customer.setAccountStatus(AccountStatus.INVITED);
        customer.setInvitationToken("un-token-de-antes-del-interruptor");
        order.setCustomer(customer);
        CustomerInvitationEmailHandler handler = new CustomerInvitationEmailHandler(composer(false), storeMailer);

        OutboxResult result = handler.handle(row(order, OutboxType.CUSTOMER_INVITATION_EMAIL));

        assertThat(result.outcome()).isEqualTo(OutboxResult.Outcome.SKIPPED);
        // verifyNoInteractions y no verify(never()).deliver(...): afirma que no se llegó siquiera a mirar el
        // servicio de correo, ni la orden, ni la URL de la tienda.
        verifyNoInteractions(storeMailer);
        verifyNoInteractions(publicUrls);
        verifyNoInteractions(orderRepository);
    }

    @Test
    @DisplayName("Etapa 5 por rubro: los dos correos dicen cómo se entrega; un retiro, dónde, y no habla de despacho")
    void bothEmailsSayHowTheOrderIsDelivered() {
        Order delivery = order(PaymentStatus.PENDING, OrderStatus.PENDING);
        delivery.setShippingMethod("Despacho a domicilio");
        delivery.setShippingMethodRef(method(ShippingMethodType.COURIER, "Entregamos de lunes a viernes"));
        Address address = new Address();
        address.setAddressLine1("Los Aromos 123");
        address.setAddressLine2("");
        delivery.setShippingAddress(address);
        delivery.setShippingCommune("Santiago");
        delivery.setShippingRegion("Metropolitana de Santiago");
        String deliveryBlock = "Entrega: Despacho a domicilio\nDirección: Los Aromos 123, Santiago, Metropolitana de Santiago\n\n";

        assertThat(composer(true).placedBody(delivery)).contains(deliveryBlock);
        assertThat(composer(true).confirmationBody(delivery)).contains(deliveryBlock)
                .endsWith("Te avisaremos cuando tu pedido sea despachado.");

        Order pickup = order(PaymentStatus.PENDING, OrderStatus.PENDING);
        pickup.setShippingMethod("Retiro en tienda");
        pickup.setShippingMethodRef(method(ShippingMethodType.PICKUP, "Av. Matta 123, de 10 a 18"));
        pickup.setShippingAddress(address);
        String pickupBlock = "Entrega: Retiro en tienda\nAv. Matta 123, de 10 a 18\n\n";

        assertThat(composer(true).placedBody(pickup)).contains(pickupBlock).doesNotContain("Los Aromos");
        assertThat(composer(true).confirmationBody(pickup)).contains(pickupBlock)
                .endsWith("Este pedido se retira en la tienda: no se despacha a tu dirección.")
                .doesNotContain("Los Aromos").doesNotContain("sea despachado");
    }

    @Test
    @DisplayName("V47: los dos correos dicen el día elegido, de entrega o de retiro, con el año")
    void bothEmailsSayTheChosenDay() {
        Order delivery = order(PaymentStatus.PENDING, OrderStatus.PENDING);
        delivery.setShippingMethod("Despacho a domicilio");
        delivery.setShippingMethodRef(method(ShippingMethodType.COURIER, null));
        delivery.setDeliveryDate(java.time.LocalDate.of(2027, 2, 13));

        assertThat(composer(true).placedBody(delivery))
                .contains("Entrega: Despacho a domicilio\nDía de entrega: sábado 13 de febrero de 2027\n");
        assertThat(composer(true).confirmationBody(delivery)).contains("Día de entrega: sábado 13 de febrero de 2027\n");

        Order pickup = order(PaymentStatus.PENDING, OrderStatus.PENDING);
        pickup.setShippingMethod("Retiro en tienda");
        pickup.setShippingMethodRef(method(ShippingMethodType.PICKUP, "Av. Matta 123"));
        pickup.setDeliveryDate(java.time.LocalDate.of(2027, 2, 13));

        assertThat(composer(true).placedBody(pickup))
                .contains("Entrega: Retiro en tienda\nDía de retiro: sábado 13 de febrero de 2027\nAv. Matta 123\n")
                .doesNotContain("Día de entrega");
    }

    @Test
    @DisplayName("Etapa 5 por rubro: sin envío configurado, los correos no hablan de la entrega")
    void theEmailsOmitTheDeliveryWithoutAMethod() {
        Order order = order(PaymentStatus.PENDING, OrderStatus.PENDING);

        assertThat(composer(true).placedBody(order)).doesNotContain("Entrega:");
        assertThat(composer(true).confirmationBody(order)).doesNotContain("Entrega:")
                .endsWith("Te avisaremos cuando tu pedido sea despachado.");
    }

    private static ShippingMethod method(ShippingMethodType type, String description) {
        ShippingMethod method = new ShippingMethod();
        method.setType(type);
        method.setDescription(description);
        return method;
    }

    private OrderPlacedEmailHandler placedHandler(boolean accountsEnabled) {
        return new OrderPlacedEmailHandler(composer(accountsEnabled), storeMailer);
    }

    private OrderEmailComposer composer(boolean accountsEnabled) {
        return new OrderEmailComposer(orderRepository, publicUrls, new CustomerAccountsPolicy(accountsEnabled),
                bankTransfers, new org.uvo.uvostore.service.report.ReportZone("America/Santiago"));
    }

    private OutboxMessage row(Order order, OutboxType type) {
        when(orderRepository.findById(order.getId())).thenReturn(Optional.of(order));
        return OutboxMessage.builder().id(1L).order(order).store(order.getStore()).type(type).dedupKey(type + ":1").build();
    }

    private static Order order(PaymentStatus paymentStatus, OrderStatus status) {
        Store store = new Store();
        store.setId(1L);
        store.setName("Tienda");
        store.setSlug("tienda");

        Order order = new Order();
        order.setId(1L);
        order.setOrderNumber("ORD-MAIL");
        order.setStore(store);
        order.setCustomerEmail("comprador@test.local");
        order.setCustomerFirstName("Comprador");
        order.setTotal(BigDecimal.valueOf(1000));
        order.setPaymentStatus(paymentStatus);
        order.setStatus(status);
        order.setItems(new ArrayList<>());
        return order;
    }
}
