package org.uvo.uvostore.service.platform;

import org.uvo.uvostore.entity.tenant.enums.BusinessType;
import org.uvo.uvostore.entity.pos.enums.PosLinkState;

import java.util.List;

/**
 * Los datos de un alta.
 *
 * <p>POS-6: ya no lleva contraseña. El dueño nace invitado y la elige él. Y {@code pos} es la conexión con
 * UvoPOS cuando el alta la pide el POS; null cuando la hace el formulario de operador.
 *
 * @param businessType el rubro (Etapa 4 por rubro); null es {@link BusinessType#OTHER}
 */
public record StoreOnboardingCommand(
        String slug,
        String domain,
        String storeName,
        String adminName,
        String adminEmail,
        BusinessType businessType,
        PosLink pos
) {

    public StoreOnboardingCommand {
        businessType = businessType == null ? BusinessType.OTHER : businessType;
    }

    /**
     * POS-6 e IMP-08. La empresa del POS y las dos llaves de la conexión, generadas por el POS (contrato §2).
     *
     * <p>{@code toString} oculta los secretos: un record los imprimiría tal cual en cualquier log o mensaje de
     * excepción que incluyera el comando.
     */
    public record PosLink(Long companyId, String companyName, String apiUrl,
                          String outboundKeyId, String outboundSecret, String inboundKeyId, String inboundSecret,
                          List<String> scopes, Integer contract, PosLinkState state) {

        /** Un alta sin estado de plataforma (contrato v1). */
        public PosLink(Long companyId, String companyName, String apiUrl,
                       String outboundKeyId, String outboundSecret, String inboundKeyId, String inboundSecret) {
            this(companyId, companyName, apiUrl, outboundKeyId, outboundSecret, inboundKeyId, inboundSecret,
                    null, null, null);
        }

        @Override
        public String toString() {
            return "PosLink[companyId=" + companyId + ", companyName=" + companyName + ", apiUrl=" + apiUrl
                    + ", outboundKeyId=" + outboundKeyId + ", inboundKeyId=" + inboundKeyId + ", state=" + state
                    + ", contract=" + contract + ", scopes=" + scopes + ", secrets=***]";
        }
    }
}
