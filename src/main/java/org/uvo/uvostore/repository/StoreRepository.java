package org.uvo.uvostore.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.uvo.uvostore.entity.tenant.Store;

import java.util.Optional;

// PROD-23: JpaSpecificationExecutor para la lista y la búsqueda de la plataforma.
@Repository
public interface StoreRepository extends JpaRepository<Store, Long>, JpaSpecificationExecutor<Store> {

    /**
     * F6: tiendas abiertas cuyo derecho de uso venció sin renovarse (AlfozAPI no respondió). Pasadas 72 h más quedan
     * restringidas (F3); la alerta avisa antes. Métrica de todo el sistema.
     */
    @Query("""
            select count(s) from Store s
            where s.status <> org.uvo.uvostore.entity.tenant.enums.StoreStatus.CLOSED
              and s.billingTokenExpiresAt is not null and s.billingTokenExpiresAt < :now
            """)
    long countEntitlementExpired(@Param("now") java.time.Instant now);
    Optional<Store> findBySlug(String slug);
    Optional<Store> findByDomain(String domain);
    boolean existsBySlug(String slug);
    boolean existsByDomain(String domain);

    /**
     * Solo el id, sin cargar la tienda en la sesión. La adopción del alta con {@code pos} la lee después con
     * {@link #findLockedById}, y una instancia ya cargada volvería de esa consulta sin refrescar.
     */
    @Query("select s.id from Store s where s.slug = :slug")
    Optional<Long> findIdBySlug(@Param("slug") String slug);

    /**
     * PROD-23. La tienda con su fila bloqueada hasta el fin de la transacción ({@code for no key update} en
     * PostgreSQL). Cada cambio de estado pasa por aquí, para que una suspensión y un cierre simultáneos no se pisen ni
     * decidan sobre un estado que ya cambió.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Store s where s.id = :id")
    Optional<Store> findLockedById(@Param("id") Long id);
}
