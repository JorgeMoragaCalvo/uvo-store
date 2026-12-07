package org.uvo.uvostore.service.payment.transfer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La lista de bancos e instituciones de la transferencia. Un alias que choca con otra institución haría que el panel
 * guarde un banco por otro, así que se revisa cada nombre y alias del archivo, no solo unos ejemplos.
 */
class TransferInstitutionCatalogTest {

    private final TransferInstitutionCatalog catalog = new TransferInstitutionCatalog();

    @Test
    @DisplayName("Trae los 18 bancos de la CMF y 7 cooperativas y cuentas de prepago, sin nombres repetidos")
    void hasBothGroups() {
        assertThat(catalog.groups()).extracting(TransferInstitutionCatalog.InstitutionGroup::name)
                .containsExactly("Bancos", "Cooperativas y prepago");
        assertThat(catalog.groups().get(0).institutions()).hasSize(18).contains("BancoEstado", "Banco de Chile",
                "Banco Santander", "Banco BCI", "Banco Itaú", "Scotiabank", "Tenpo Bank");
        assertThat(catalog.groups().get(1).institutions()).hasSize(7).contains("Coopeuch", "Mercado Pago",
                "Prepago Los Héroes");

        Set<String> names = new HashSet<>();
        catalog.groups().forEach(g -> g.institutions().forEach(n ->
                assertThat(names.add(n)).as("institución repetida %s", n).isTrue()));
    }

    @Test
    @DisplayName("Cada nombre y cada alias del archivo lleva a su institución")
    void everyNameAndAliasResolvesToItsInstitution() throws Exception {
        JsonNode file;
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(TransferInstitutionCatalog.RESOURCE)) {
            file = new ObjectMapper().readTree(in);
        }
        int checked = 0;
        for (JsonNode group : file.get("groups")) {
            for (JsonNode institution : group.get("institutions")) {
                String name = institution.get("name").asText();
                assertThat(catalog.resolve(name)).contains(name);
                for (JsonNode alias : institution.get("aliases")) {
                    assertThat(catalog.resolve(alias.asText())).as("alias %s", alias.asText()).contains(name);
                    checked++;
                }
            }
        }
        assertThat(checked).isGreaterThan(20);
    }

    @Test
    @DisplayName("Reconoce lo escrito a mano sin importar tildes, mayúsculas, espacios ni el prefijo «Banco»")
    void resolvesHandwrittenVariants() {
        assertThat(catalog.resolve("banco estado")).contains("BancoEstado");
        assertThat(catalog.resolve("  Estado ")).contains("BancoEstado");
        assertThat(catalog.resolve("BANCO DE CHILE")).contains("Banco de Chile");
        assertThat(catalog.resolve("Itau Corpbanca")).contains("Banco Itaú");
        assertThat(catalog.resolve("santander")).contains("Banco Santander");
        assertThat(catalog.resolve("mercadopago")).contains("Mercado Pago");
        assertThat(catalog.resolve("los heroes")).contains("Prepago Los Héroes");
        assertThat(catalog.resolve("Banco Security")).contains("Banco BICE");
    }

    @Test
    @DisplayName("Lo ambiguo o desconocido no se reconoce y queda como «Otro»")
    void leavesUnknownAndAmbiguousTextAlone() {
        assertThat(catalog.resolve("Tenpo")).isEmpty(); // ¿Tenpo Bank o Tenpo Prepago?
        assertThat(catalog.resolve("Banco Inventado")).isEmpty();
        assertThat(catalog.resolve("Banco")).isEmpty();
        assertThat(catalog.resolve("")).isEmpty();
        assertThat(catalog.resolve(null)).isEmpty();
    }
}
