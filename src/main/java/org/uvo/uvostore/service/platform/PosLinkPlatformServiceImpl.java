package org.uvo.uvostore.service.platform;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.audit.enums.AuditAction;
import org.uvo.uvostore.entity.audit.enums.AuditTargetType;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.entity.pos.PosConnectionKey;
import org.uvo.uvostore.entity.pos.enums.PosLinkState;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.PosConnectionRepository;
import org.uvo.uvostore.repository.StoreRepository;
import org.uvo.uvostore.security.UvoHmac;
import org.uvo.uvostore.service.BusinessException;
import org.uvo.uvostore.service.audit.AuditDiff;
import org.uvo.uvostore.service.audit.AuditEntry;
import org.uvo.uvostore.service.audit.AuditTrail;
import org.uvo.uvostore.service.pos.PosConnectionKeyService;
import org.uvo.uvostore.service.pos.PosScopes;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * Contrato v2 §3.3, del lado tienda. Ver {@link PosLinkPlatformService}.
 *
 * <ul>
 *   <li><b>La conexión</b> es la única de la tienda, bloqueada para escribir ({@code findForUpdateByStoreId}): dos
 *       cambios de estado a la vez se aplican uno tras otro y el de {@code seq} menor pierde. Sin conexión, 404; con
 *       más de una (no lo permite ningún alta de hoy), 400.</li>
 *   <li><b>{@code PAUSADA}</b> solo se registra: es AlfozAPI quien contesta {@code 409 CONNECTION_PAUSED} a las ventas
 *       y comandos, y la tienda las deja en su outbox. Desactivar la conexión aquí sería peor: {@code PosOrderNotifier}
 *       dejaría de encolar las ventas y se perderían en vez de esperar.</li>
 *   <li><b>{@code REVOCADA}</b> revoca todas las llaves y desactiva la conexión en la misma transacción, y desde ahí
 *       nada la cambia: AlfozAPI no la saca de ese estado y una tienda que acepte otro estado después volvería a
 *       recibir avisos de una conexión muerta.</li>
 *   <li><b>Auditoría</b> ({@code POS_CONNECTION_UPDATE}, {@code POS_KEY_INSTALL}, {@code POS_KEY_REVOKE}) con la tienda
 *       nombrada a mano, como toda acción de plataforma: el {@code Host} de {@code /api/platform/**} no es la tienda.
 *       Nunca un secreto; un reintento que no cambia nada no deja fila.</li>
 * </ul>
 */
@Service
public class PosLinkPlatformServiceImpl implements PosLinkPlatformService {

    private final StoreRepository storeRepository;
    private final PosConnectionRepository connectionRepository;
    private final PosConnectionKeyService keyService;
    private final AuditTrail auditTrail;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public PosLinkPlatformServiceImpl(StoreRepository storeRepository, PosConnectionRepository connectionRepository,
                                      PosConnectionKeyService keyService, AuditTrail auditTrail) {
        this(storeRepository, connectionRepository, keyService, auditTrail, Clock.systemUTC());
    }

    PosLinkPlatformServiceImpl(StoreRepository storeRepository, PosConnectionRepository connectionRepository,
                               PosConnectionKeyService keyService, AuditTrail auditTrail, Clock clock) {
        this.storeRepository = storeRepository;
        this.connectionRepository = connectionRepository;
        this.keyService = keyService;
        this.auditTrail = auditTrail;
        this.clock = clock;
    }

    @Override
    @Transactional
    public PosLinkStateResponse updateConnection(Long storeId, UpdateCommand command) {
        if (command.seq() < 1) {
            throw new BusinessException("El seq debe ser positivo.");
        }
        if (command.state() == null) {
            throw new BusinessException("Falta el estado de la conexión.");
        }
        if (command.contract() != null && command.contract() != 1 && command.contract() != 2) {
            throw new BusinessException("La versión de contrato debe ser 1 o 2.");
        }
        String scopes = PosScopes.normalize(command.scopes());
        PosConnection connection = lockedConnection(storeId);
        if (command.seq() <= connection.getStateSeq()) {
            return stateOf(storeId, connection, false);
        }
        if (connection.getLinkState() == PosLinkState.REVOCADA && command.state() != PosLinkState.REVOCADA) {
            throw new BusinessException("La conexión está revocada: no cambia de estado.");
        }

        PosLinkState previousState = connection.getLinkState();
        Short previousContract = connection.getContract();
        String previousScopes = connection.getScopes();
        boolean wasActive = connection.isActive();

        connection.setLinkState(command.state());
        connection.setStateSeq(command.seq());
        if (command.contract() != null) {
            connection.setContract(command.contract().shortValue());
        }
        if (scopes != null) {
            connection.setScopes(scopes);
        }
        connection.setStateChangedAt(command.changedAt() != null ? command.changedAt() : clock.instant());
        if (command.state() == PosLinkState.REVOCADA) {
            for (PosConnectionKeyService.KeyView key : keyService.describe(connection)) {
                if (key.revokedAt() == null) {
                    keyService.revoke(connection, key.direction(), key.keyId());
                }
            }
            connection.setActive(false);
        }

        auditTrail.record(AuditEntry.of(AuditAction.POS_CONNECTION_UPDATE, AuditTargetType.POS_CONNECTION, connection.getId())
                .forStore(storeId)
                .details(AuditDiff.create()
                        .with("seq", command.seq())
                        .value("state", previousState == null ? null : previousState.name(), command.state().name())
                        .value("contract", previousContract, connection.getContract())
                        .value("scopes", previousScopes, connection.getScopes())
                        .value("active", wasActive, connection.isActive())));
        return stateOf(storeId, connection, true);
    }

    @Override
    @Transactional
    public PosKeyResponse installKey(Long storeId, InstallKeyCommand command) {
        if (command.direction() == null) {
            throw new BusinessException("Falta la dirección de la llave (OUTBOUND o INBOUND).");
        }
        PosConnection connection = lockedConnection(storeId);
        if (connection.getLinkState() == PosLinkState.REVOCADA) {
            throw new BusinessException("La conexión está revocada: no admite llaves nuevas.");
        }
        String previous = command.previousKeyId() == null || command.previousKeyId().isBlank()
                ? null : command.previousKeyId().trim();
        if (previous != null) {
            boolean own = keyService.findOwn(connection, previous)
                    .filter(key -> key.getDirection() == command.direction())
                    .isPresent();
            if (!own) {
                throw new BusinessException("La llave anterior " + previous + " no es de esta conexión en esa dirección.");
            }
        }
        String keyId = command.keyId() == null ? null : command.keyId().trim();
        boolean installed = keyService.install(connection, command.direction(), keyId, command.secret(),
                command.previousExpiresAt());
        boolean wasActive = connection.isActive();
        if (installed && !connection.isActive() && keyService.hasUsableKeys(connection)) {
            // La conexión se había desactivado por quedarse sin una llave vigente (una revocación desde el panel):
            // con la nueva vuelve a poder firmar.
            connection.setActive(true);
        }
        if (installed) {
            auditTrail.record(AuditEntry.of(AuditAction.POS_KEY_INSTALL, AuditTargetType.POS_CONNECTION, connection.getId())
                    .forStore(storeId)
                    .details(AuditDiff.create()
                            .with("direction", command.direction().name())
                            .with("keyId", keyId)
                            .with("previousKeyId", previous)
                            .value("active", wasActive, connection.isActive())));
        }
        return new PosKeyResponse(storeId, keyId, command.direction().name(), installed, connection.isActive());
    }

    @Override
    @Transactional
    public PosKeyResponse revokeKey(Long storeId, String keyId) {
        PosConnection connection = lockedConnection(storeId);
        String trimmed = keyId == null ? null : keyId.trim();
        if (!UvoHmac.isValidKeyId(trimmed)) {
            throw new NoSuchElementException("La conexión no tiene esa llave");
        }
        PosConnectionKey key = keyService.findOwn(connection, trimmed)
                .orElseThrow(() -> new NoSuchElementException("La conexión no tiene la llave " + trimmed));
        boolean revoked = keyService.revoke(connection, key.getDirection(), trimmed);
        boolean wasActive = connection.isActive();
        if (revoked && !keyService.hasUsableKeys(connection)) {
            connection.setActive(false);
        }
        if (revoked) {
            auditTrail.record(AuditEntry.of(AuditAction.POS_KEY_REVOKE, AuditTargetType.POS_CONNECTION, connection.getId())
                    .forStore(storeId)
                    .details(AuditDiff.create()
                            .with("direction", key.getDirection().name())
                            .with("keyId", trimmed)
                            .value("active", wasActive, connection.isActive())));
        }
        return new PosKeyResponse(storeId, trimmed, key.getDirection().name(), revoked, connection.isActive());
    }

    private PosConnection lockedConnection(Long storeId) {
        Store store = storeRepository.findById(storeId)
                .orElseThrow(() -> new NoSuchElementException("Store " + storeId + " not found"));
        if (store.isClosed()) {
            throw new BusinessException("La tienda está cerrada");
        }
        List<PosConnection> connections = connectionRepository.findForUpdateByStoreId(storeId);
        if (connections.isEmpty()) {
            throw new NoSuchElementException("La tienda no tiene conexión con UvoPOS");
        }
        if (connections.size() > 1) {
            throw new BusinessException("La tienda tiene más de una conexión con UvoPOS.");
        }
        return connections.get(0);
    }

    private static PosLinkStateResponse stateOf(Long storeId, PosConnection connection, boolean applied) {
        return new PosLinkStateResponse(storeId, connection.getCompanyId(),
                connection.getLinkState() == null ? null : connection.getLinkState().name(), connection.getStateSeq(),
                connection.getContract() == null ? null : connection.getContract().intValue(),
                PosScopes.read(connection.getScopes()), connection.isActive(), applied);
    }

}
