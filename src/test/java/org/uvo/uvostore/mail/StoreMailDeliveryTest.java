package org.uvo.uvostore.mail;

import jakarta.mail.Address;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.uvo.uvostore.entity.mail.StoreMailSettings;
import org.uvo.uvostore.entity.mail.StoreMailSubscription;
import org.uvo.uvostore.entity.mail.enums.MailSubscriptionStatus;
import org.uvo.uvostore.entity.mail.enums.SmtpSecurity;
import org.uvo.uvostore.entity.mail.enums.StoreMailMode;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.StoreMailSettingsRepository;
import org.uvo.uvostore.repository.StoreMailSubscriptionRepository;
import org.uvo.uvostore.service.mail.MailPeriods;
import org.uvo.uvostore.service.mail.SmtpSenderFactory;
import org.uvo.uvostore.service.mail.StoreMailUsage;
import org.uvo.uvostore.service.mail.StoreMailer;
import org.uvo.uvostore.service.outbox.EmailDraft;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * V49. Por dónde sale un correo de la tienda: por su SMTP, por el de la plataforma con cuota, o por ninguno. Los dos
 * SMTP son dobles: el de la plataforma reemplaza el bean, el de la tienda sale de la fábrica.
 */
@SpringBootTest(properties = "spring.mail.host=smtp.plataforma.test")
class StoreMailDeliveryTest extends IntegrationTestSupport {

    @MockitoBean
    private JavaMailSender platformSender;

    @MockitoBean
    private SmtpSenderFactory senderFactory;

    @Autowired
    private StoreMailer mailer;

    @Autowired
    private StoreMailSettingsRepository settingsRepository;

    @Autowired
    private StoreMailSubscriptionRepository subscriptionRepository;

    @Autowired
    private StoreMailUsage usage;

    @Autowired
    private MailPeriods periods;

    private Store store;

    @BeforeEach
    void setUp() {
        store = createStore("envio");
        when(platformSender.createMimeMessage()).thenAnswer(i -> new MimeMessage((Session) null));
    }

    @Test
    @DisplayName("Sin servicio, el correo se omite y no se toca ningún SMTP")
    void withoutServiceNothingIsSent() {
        StoreMailer.Result result = mailer.deliver(store.getId(), draft());

        assertThat(result.outcome()).isEqualTo(StoreMailer.Result.Outcome.SKIPPED);
        assertThat(result.reason()).isEqualTo(StoreMailer.NOT_CONFIGURED);
        verify(platformSender, never()).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("Con SMTP propio sale por el de la tienda, a su nombre, con la boleta adjunta")
    void ownSmtpSendsAsTheStore() throws Exception {
        StoreMailSettings settings = StoreMailSettings.empty(store.getId());
        settings.setMode(StoreMailMode.OWN_SMTP);
        settings.setSmtpHost("8.8.8.8");
        settings.setSmtpPort(587);
        settings.setSmtpSecurity(SmtpSecurity.STARTTLS);
        settings.setFromEmail("ventas@tienda.cl");
        settings.setFromName("Mi Tienda");
        settings.setReplyTo("contacto@tienda.cl");
        settingsRepository.save(settings);
        JavaMailSender own = mock(JavaMailSender.class);
        when(own.createMimeMessage()).thenAnswer(i -> new MimeMessage((Session) null));
        when(senderFactory.create(any())).thenReturn(own);

        StoreMailer.Result result = mailer.deliver(store.getId(), EmailDraft.withAttachment("comprador@test.local",
                "Boleta electrónica N° 10", "Adjuntamos tu boleta", "boleta-10.pdf", "%PDF-1.4".getBytes()));

        assertThat(result.outcome()).isEqualTo(StoreMailer.Result.Outcome.SENT);
        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(own).send(sent.capture());
        verify(platformSender, never()).send(any(MimeMessage.class));
        MimeMessage message = sent.getValue();
        InternetAddress from = (InternetAddress) message.getFrom()[0];
        assertThat(from.getAddress()).isEqualTo("ventas@tienda.cl");
        assertThat(from.getPersonal()).isEqualTo("Mi Tienda");
        assertThat(((InternetAddress) message.getReplyTo()[0]).getAddress()).isEqualTo("contacto@tienda.cl");
        MimeMultipart multipart = (MimeMultipart) message.getContent();
        boolean hasPdf = false;
        for (int i = 0; i < multipart.getCount(); i++) {
            if ("boleta-10.pdf".equals(multipart.getBodyPart(i).getFileName())) {
                hasPdf = true;
            }
        }
        assertThat(hasPdf).isTrue();
    }

    @Test
    @DisplayName("Un SMTP propio que ahora apunta a la red interna no se usa: queda no disponible")
    void ownSmtpIsGuardedAtSendTime() {
        StoreMailSettings settings = StoreMailSettings.empty(store.getId());
        settings.setMode(StoreMailMode.OWN_SMTP);
        settings.setSmtpHost("127.0.0.1");
        settings.setSmtpPort(587);
        settings.setSmtpSecurity(SmtpSecurity.STARTTLS);
        settings.setFromEmail("ventas@tienda.cl");
        settingsRepository.save(settings);

        StoreMailer.Result result = mailer.deliver(store.getId(), draft());

        assertThat(result.outcome()).isEqualTo(StoreMailer.Result.Outcome.UNAVAILABLE);
        verify(senderFactory, never()).create(any());
    }

    @Test
    @DisplayName("Por la plataforma sale con su dirección y el nombre de la tienda, y cuenta en la cuota del mes")
    void platformSendsAndCountsTheQuota() throws Exception {
        platformMode(2);

        assertThat(mailer.deliver(store.getId(), draft()).outcome()).isEqualTo(StoreMailer.Result.Outcome.SENT);
        assertThat(mailer.deliver(store.getId(), draft()).outcome()).isEqualTo(StoreMailer.Result.Outcome.SENT);
        StoreMailer.Result third = mailer.deliver(store.getId(), draft());

        assertThat(third.outcome()).isEqualTo(StoreMailer.Result.Outcome.UNAVAILABLE);
        assertThat(third.reason()).contains("cuota");
        assertThat(usage.used(store.getId(), periods.keyOf(Instant.now()))).isEqualTo(2);
        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(platformSender, org.mockito.Mockito.times(2)).send(sent.capture());
        InternetAddress from = (InternetAddress) sent.getValue().getFrom()[0];
        assertThat(from.getPersonal()).isEqualTo(store.getName());
        Address[] replyTo = sent.getValue().getReplyTo();
        assertThat(((InternetAddress) replyTo[0]).getAddress()).isEqualTo("ventas@tienda.cl");
    }

    @Test
    @DisplayName("Con el dominio de la tienda verificado, la plataforma firma como ese dominio")
    void platformSignsWithTheVerifiedDomain() throws Exception {
        StoreMailSettings settings = platformMode(10);
        settings.setSenderDomain("tienda.cl");
        settings.setSenderDomainVerifiedAt(Instant.now());
        settingsRepository.save(settings);

        mailer.deliver(store.getId(), draft());

        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(platformSender).send(sent.capture());
        assertThat(((InternetAddress) sent.getValue().getFrom()[0]).getAddress()).isEqualTo("no-reply@tienda.cl");
    }

    @Test
    @DisplayName("Un envío que falla devuelve su cupo")
    void aFailedSendReleasesTheQuota() {
        platformMode(1);
        doThrow(new MailSendException("Connection refused")).when(platformSender).send(any(MimeMessage.class));

        assertThatThrownBy(() -> mailer.deliver(store.getId(), draft())).isInstanceOf(MailSendException.class);

        assertThat(usage.used(store.getId(), periods.keyOf(Instant.now()))).isZero();
    }

    @Test
    @DisplayName("Con el plan vencido, la plataforma no envía y queda no disponible")
    void anExpiredPlanDoesNotSend() {
        StoreMailSettings settings = platformMode(10);
        StoreMailSubscription subscription = subscriptionRepository
                .findByStoreIdOrderByStartedAtDescIdDesc(store.getId()).get(0);
        subscription.setStatus(MailSubscriptionStatus.CANCELLED);
        subscription.setCancelledAt(Instant.now().minusSeconds(7200));
        subscription.setEndsAt(Instant.now().minusSeconds(3600));
        subscriptionRepository.save(subscription);
        assertThat(settings.getMode()).isEqualTo(StoreMailMode.PLATFORM);

        StoreMailer.Result result = mailer.deliver(store.getId(), draft());

        assertThat(result.outcome()).isEqualTo(StoreMailer.Result.Outcome.UNAVAILABLE);
        verify(platformSender, never()).send(any(MimeMessage.class));
    }

    private StoreMailSettings platformMode(int quota) {
        Long planId = jdbcTemplate.queryForObject("""
                INSERT INTO mail_plans (code, name, monthly_quota, monthly_price) VALUES (?, 'Prueba', ?, 1000)
                RETURNING id
                """, Long.class, "prueba-" + nextSeq(), quota);
        StoreMailSubscription subscription = new StoreMailSubscription();
        subscription.setStoreId(store.getId());
        subscription.setPlanId(planId);
        subscription.setPlanName("Prueba");
        subscription.setMonthlyQuota(quota);
        subscription.setMonthlyPrice(BigDecimal.valueOf(1000));
        subscription.setStatus(MailSubscriptionStatus.ACTIVE);
        subscription.setStartedAt(Instant.now().minusSeconds(60));
        subscriptionRepository.save(subscription);
        StoreMailSettings settings = StoreMailSettings.empty(store.getId());
        settings.setMode(StoreMailMode.PLATFORM);
        settings.setFromEmail("ventas@tienda.cl");
        return settingsRepository.save(settings);
    }

    private static EmailDraft draft() {
        return EmailDraft.of("comprador@test.local", "Recibimos tu pedido", "Hola");
    }
}
