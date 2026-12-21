package org.uvo.uvostore.mail;

import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.uvo.uvostore.entity.mail.StoreMailSettings;
import org.uvo.uvostore.entity.mail.enums.SmtpSecurity;
import org.uvo.uvostore.entity.mail.enums.StoreMailMode;
import org.uvo.uvostore.entity.security.User;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.StoreMailSettingsRepository;
import org.uvo.uvostore.service.mail.FreeMailService;
import org.uvo.uvostore.service.mail.MailPeriods;
import org.uvo.uvostore.service.mail.SmtpSenderFactory;
import org.uvo.uvostore.service.mail.StoreMailUsage;
import org.uvo.uvostore.service.mail.StoreMailer;
import org.uvo.uvostore.service.outbox.EmailDraft;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * V65. El correo gratuito de la plataforma: lo usa una tienda sin servicio propio mientras ROOT lo tenga encendido,
 * hasta el límite del mes, salvo que ROOT la haya excluido. El SMTP de la plataforma es un doble.
 */
@SpringBootTest(properties = "spring.mail.host=smtp.plataforma.test")
class FreeMailTest extends IntegrationTestSupport {

    @Value("${app.platform-api-key}")
    private String platformKey;

    @MockitoBean
    private JavaMailSender platformSender;

    @MockitoBean
    private SmtpSenderFactory senderFactory;

    @Autowired
    private StoreMailer mailer;

    @Autowired
    private FreeMailService freeMail;

    @Autowired
    private StoreMailSettingsRepository settingsRepository;

    @Autowired
    private StoreMailUsage usage;

    @Autowired
    private MailPeriods periods;

    @Autowired
    private NamedParameterJdbcTemplate jdbc;

    private Store store;

    @BeforeEach
    void setUp() {
        store = createStore("gratis");
        when(platformSender.createMimeMessage()).thenAnswer(i -> new MimeMessage((Session) null));
    }

    @Test
    @DisplayName("Apagado, una tienda sin servicio sigue sin enviar")
    void offMeansNothingIsSent() {
        StoreMailer.Result result = mailer.deliver(store.getId(), draft());

        assertThat(result.outcome()).isEqualTo(StoreMailer.Result.Outcome.SKIPPED);
        assertThat(result.reason()).isEqualTo(StoreMailer.NOT_CONFIGURED);
        verify(platformSender, never()).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("Encendido, sale por la plataforma a nombre de la tienda, responde a su contacto y cuenta aparte")
    void onSendsThroughThePlatform() throws Exception {
        freeMail.update(true, 5);

        StoreMailer.Result result = mailer.deliver(store.getId(), draft());

        assertThat(result.outcome()).isEqualTo(StoreMailer.Result.Outcome.SENT);
        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(platformSender).send(sent.capture());
        InternetAddress from = (InternetAddress) sent.getValue().getFrom()[0];
        assertThat(from.getPersonal()).isEqualTo(store.getName());
        String period = periods.keyOf(Instant.now());
        assertThat(usage.usedFree(store.getId(), period)).isEqualTo(1);
        assertThat(usage.used(store.getId(), period)).isZero();
    }

    @Test
    @DisplayName("Al llegar al límite del mes, lo que sigue falla y no sale")
    void theMonthlyLimitCutsOff() {
        freeMail.update(true, 2);

        assertThat(mailer.deliver(store.getId(), draft()).outcome()).isEqualTo(StoreMailer.Result.Outcome.SENT);
        assertThat(mailer.deliver(store.getId(), draft()).outcome()).isEqualTo(StoreMailer.Result.Outcome.SENT);
        StoreMailer.Result third = mailer.deliver(store.getId(), draft());

        assertThat(third.outcome()).isEqualTo(StoreMailer.Result.Outcome.UNAVAILABLE);
        assertThat(third.reason()).contains("límite de 2 correos gratuitos");
        verify(platformSender, times(2)).send(any(MimeMessage.class));
        assertThat(freeMail.statusOf(store.getId()).limitReached()).isTrue();
    }

    @Test
    @DisplayName("Un envío que falla devuelve su cupo")
    void aFailedSendGivesTheSlotBack() {
        freeMail.update(true, 5);
        doThrow(new MailSendException("caído")).when(platformSender).send(any(MimeMessage.class));

        assertThatThrownBy(() -> mailer.deliver(store.getId(), draft())).isInstanceOf(MailSendException.class);

        assertThat(usage.usedFree(store.getId(), periods.keyOf(Instant.now()))).isZero();
    }

    @Test
    @DisplayName("Una tienda excluida no lo usa, y al reincluirla vuelve a usarlo")
    void anExcludedStoreDoesNotUseIt() {
        freeMail.update(true, 5);
        freeMail.exclude(store.getId(), "Envíos masivos");

        assertThat(mailer.deliver(store.getId(), draft()).outcome()).isEqualTo(StoreMailer.Result.Outcome.SKIPPED);
        verify(platformSender, never()).send(any(MimeMessage.class));

        freeMail.include(store.getId());
        assertThat(mailer.deliver(store.getId(), draft()).outcome()).isEqualTo(StoreMailer.Result.Outcome.SENT);
    }

    @Test
    @DisplayName("Con SMTP propio, la tienda sigue usando el suyo aunque el gratuito esté encendido")
    void ownSmtpWins() {
        freeMail.update(true, 5);
        StoreMailSettings settings = StoreMailSettings.empty(store.getId());
        settings.setMode(StoreMailMode.OWN_SMTP);
        settings.setSmtpHost("8.8.8.8");
        settings.setSmtpPort(587);
        settings.setSmtpSecurity(SmtpSecurity.STARTTLS);
        settings.setFromEmail("ventas@tienda.cl");
        settingsRepository.save(settings);
        JavaMailSender own = mock(JavaMailSender.class);
        when(own.createMimeMessage()).thenAnswer(i -> new MimeMessage((Session) null));
        when(senderFactory.create(any())).thenReturn(own);

        assertThat(mailer.deliver(store.getId(), draft()).outcome()).isEqualTo(StoreMailer.Result.Outcome.SENT);

        verify(own).send(any(MimeMessage.class));
        verify(platformSender, never()).send(any(MimeMessage.class));
        assertThat(usage.usedFree(store.getId(), periods.keyOf(Instant.now()))).isZero();
    }

    @Test
    @DisplayName("La API de plataforma lo enciende, lo informa por tienda y audita sin repetir")
    void platformApi() throws Exception {
        mockMvc.perform(platform(put("/api/platform/mail/free-service"))
                        .content("{\"enabled\":true,\"monthlyLimit\":0}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(platform(put("/api/platform/mail/free-service"))
                        .content("{\"enabled\":true,\"monthlyLimit\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.monthlyLimit").value(3))
                .andExpect(jsonPath("$.updatedBy").value("root-test"));
        mockMvc.perform(platform(put("/api/platform/mail/free-service")).content("{\"enabled\":true}"))
                .andExpect(status().isOk());
        assertThat(globalAuditRows()).isEqualTo(1);

        mailer.deliver(store.getId(), draft());
        mockMvc.perform(platform(put("/api/platform/stores/" + store.getId() + "/mail-free-exclusion"))
                        .content("{\"reason\":\"Envíos masivos\"}"))
                .andExpect(status().isNoContent());

        mockMvc.perform(platform(get("/api/platform/mail/free-service")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.config.enabled").value(true))
                .andExpect(jsonPath("$.stores[?(@.storeId == " + store.getId() + ")].freeSent").value(1))
                .andExpect(jsonPath("$.stores[?(@.storeId == " + store.getId() + ")].excluded").value(true))
                .andExpect(jsonPath("$.stores[?(@.storeId == " + store.getId() + ")].excludedBy").value("root-test"))
                .andExpect(jsonPath("$.stores[?(@.storeId == " + store.getId() + ")].mode").value("NONE"));

        mockMvc.perform(platform(delete("/api/platform/stores/" + store.getId() + "/mail-free-exclusion")))
                .andExpect(status().isNoContent());
        mockMvc.perform(platform(delete("/api/platform/stores/" + store.getId() + "/mail-free-exclusion")))
                .andExpect(status().isNoContent());
        assertThat(auditRows(store, "MAIL_FREE_EXCLUSION_UPDATE")).hasSize(2);
        mockMvc.perform(platform(get("/api/platform/mail/free-service")).param("period", "2026-13"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("El panel de la tienda ve si tiene el servicio gratuito y cuánto lleva")
    void thePanelSeesIt() throws Exception {
        User admin = createAdmin(store, "gratis");
        String token = loginAdmin(store, admin);
        freeMail.update(true, 4);
        mailer.deliver(store.getId(), draft());

        mockMvc.perform(get("/api/admin/mail").header("Host", hostHeader(store))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("NONE"))
                .andExpect(jsonPath("$.freeService.enabled").value(true))
                .andExpect(jsonPath("$.freeService.available").value(true))
                .andExpect(jsonPath("$.freeService.monthlyLimit").value(4))
                .andExpect(jsonPath("$.freeService.usedThisMonth").value(1))
                .andExpect(jsonPath("$.freeService.limitReached").value(false));
    }

    private long globalAuditRows() {
        Long count = jdbc.queryForObject("""
                SELECT count(*) FROM audit_events
                WHERE action = 'MAIL_FREE_SERVICE_UPDATE' AND store_id IS NULL AND actor_label = 'root-test'
                """, new MapSqlParameterSource(), Long.class);
        return count == null ? 0 : count;
    }

    private MockHttpServletRequestBuilder platform(MockHttpServletRequestBuilder builder) {
        return builder.header("X-Platform-Key", platformKey).header("X-Platform-Operator", "root-test")
                .contentType("application/json");
    }

    private static EmailDraft draft() {
        return EmailDraft.of("comprador@test.local", "Recibimos tu pedido", "Hola");
    }
}
