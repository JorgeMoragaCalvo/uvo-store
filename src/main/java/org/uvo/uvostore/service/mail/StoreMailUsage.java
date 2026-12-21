package org.uvo.uvostore.service.mail;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * V56. Los correos enviados por el servicio de la plataforma, por tienda y mes. Se reservan antes de enviar con un
 * UPDATE condicionado a la cuota (C5: el número de filas afectadas es la única respuesta fiable), así dos envíos a la
 * vez no pasan los dos el último cupo. Quien envía (el despachador, la prueba del panel) no está en una transacción,
 * así que cada operación se confirma sola.
 */
@Component
public class StoreMailUsage {

    private final NamedParameterJdbcTemplate jdbc;

    public StoreMailUsage(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Reserva un correo si queda cupo; {@code false} si la cuota del mes ya se usó entera. */
    @Transactional
    public boolean claim(Long storeId, String period, int quota) {
        MapSqlParameterSource params = params(storeId, period).addValue("quota", quota);
        jdbc.update("""
                INSERT INTO store_mail_usage (store_id, period, sent_count) VALUES (:store, :period, 0)
                ON CONFLICT (store_id, period) DO NOTHING
                """, params);
        return jdbc.update("""
                UPDATE store_mail_usage SET sent_count = sent_count + 1
                WHERE store_id = :store AND period = :period AND sent_count < :quota
                """, params) == 1;
    }

    /** Devuelve lo reservado por un envío que falló. */
    @Transactional
    public void release(Long storeId, String period) {
        jdbc.update("""
                UPDATE store_mail_usage SET sent_count = sent_count - 1
                WHERE store_id = :store AND period = :period AND sent_count > 0
                """, params(storeId, period));
    }

    public int used(Long storeId, String period) {
        List<Integer> counts = jdbc.queryForList(
                "SELECT sent_count FROM store_mail_usage WHERE store_id = :store AND period = :period",
                params(storeId, period), Integer.class);
        return counts.isEmpty() ? 0 : counts.get(0);
    }

    /**
     * V65. Reserva un correo del servicio gratuito si la tienda no llegó al límite del mes; {@code false} si llegó. Va
     * en su propia columna: lo gratuito no gasta la cuota de un plan contratado, ni al revés.
     */
    @Transactional
    public boolean claimFree(Long storeId, String period, int limit) {
        MapSqlParameterSource params = params(storeId, period).addValue("limit", limit);
        jdbc.update("""
                INSERT INTO store_mail_usage (store_id, period, sent_count) VALUES (:store, :period, 0)
                ON CONFLICT (store_id, period) DO NOTHING
                """, params);
        return jdbc.update("""
                UPDATE store_mail_usage SET free_sent_count = free_sent_count + 1
                WHERE store_id = :store AND period = :period AND free_sent_count < :limit
                """, params) == 1;
    }

    /** V65. Devuelve lo reservado del servicio gratuito por un envío que falló. */
    @Transactional
    public void releaseFree(Long storeId, String period) {
        jdbc.update("""
                UPDATE store_mail_usage SET free_sent_count = free_sent_count - 1
                WHERE store_id = :store AND period = :period AND free_sent_count > 0
                """, params(storeId, period));
    }

    public int usedFree(Long storeId, String period) {
        List<Integer> counts = jdbc.queryForList(
                "SELECT free_sent_count FROM store_mail_usage WHERE store_id = :store AND period = :period",
                params(storeId, period), Integer.class);
        return counts.isEmpty() ? 0 : counts.get(0);
    }

    private static MapSqlParameterSource params(Long storeId, String period) {
        return new MapSqlParameterSource().addValue("store", storeId).addValue("period", period);
    }
}
