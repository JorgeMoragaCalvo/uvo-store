package org.uvo.uvostore.service.pos;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.security.UvoHmac;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Contrato v2 §9. Los PDF de las notas de crédito de una venta web (V55), con las dos transacciones cortas a cada lado
 * de la llamada al POS, como {@link PosSaleDocumentPdfStore}. Por SQL y no por una entidad: la tabla solo se escribe
 * con un upsert y se lee en tres consultas, y el PDF es la única columna pesada.
 */
@Component
public class PosCreditNotePdfStore {

    /** Qué hacer con una fila: pedir el PDF de la nota {@code reversalSeq} de {@code documentId}, u omitirla. */
    public record Target(Long documentId, String reason) {
        public boolean fetch() {
            return documentId != null;
        }
    }

    private final NamedParameterJdbcTemplate jdbc;

    public PosCreditNotePdfStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public Target target(Long orderId, Long companyId, int reversalSeq, long folio) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT d.id AS document_id, n.status, n.folio
                FROM order_pos_documents d JOIN order_pos_credit_notes n ON n.document_id = d.id
                WHERE d.order_id = :order AND d.company_id = :company AND n.reversal_seq = :seq
                """, new MapSqlParameterSource("order", orderId).addValue("company", companyId)
                .addValue("seq", reversalSeq));
        if (rows.isEmpty()) {
            return new Target(null, "La orden no tiene esa nota de crédito de esa empresa");
        }
        Map<String, Object> row = rows.get(0);
        Long documentId = ((Number) row.get("document_id")).longValue();
        Number current = (Number) row.get("folio");
        if (!"EMITIDO".equals(row.get("status")) || current == null || current.longValue() != folio) {
            return new Target(null, "La nota de crédito cambió desde que se pidió su PDF");
        }
        if (storedFolio(documentId, reversalSeq).filter(f -> f == folio).isPresent()) {
            return new Target(null, "El PDF de esa nota ya está guardado");
        }
        return new Target(documentId, null);
    }

    /** El folio de la nota cuyo PDF está guardado, si hay uno. */
    @Transactional(readOnly = true)
    public Optional<Long> storedFolio(Long documentId, int reversalSeq) {
        return jdbc.queryForList("SELECT folio FROM order_pos_credit_note_pdfs WHERE document_id = :d "
                        + "AND reversal_seq = :s", new MapSqlParameterSource("d", documentId).addValue("s", reversalSeq),
                Long.class).stream().findFirst();
    }

    @Transactional
    public void save(Long documentId, int reversalSeq, long folio, byte[] pdf) {
        jdbc.update("""
                INSERT INTO order_pos_credit_note_pdfs (document_id, reversal_seq, folio, content, content_sha256,
                                                        size_bytes, fetched_at)
                VALUES (:d, :s, :f, :content, :sha, :size, now())
                ON CONFLICT (document_id, reversal_seq) DO UPDATE SET
                    folio = EXCLUDED.folio, content = EXCLUDED.content, content_sha256 = EXCLUDED.content_sha256,
                    size_bytes = EXCLUDED.size_bytes, fetched_at = EXCLUDED.fetched_at
                """, new MapSqlParameterSource("d", documentId).addValue("s", reversalSeq).addValue("f", folio)
                .addValue("content", pdf).addValue("sha", UvoHmac.sha256Hex(pdf)).addValue("size", pdf.length));
    }

    /** Qué notas de esos documentos tienen PDF, como {@code "<documento>:<reversa>:<folio>"}, sin leer los bytes. */
    @Transactional(readOnly = true)
    public Set<String> available(Collection<Long> documentIds) {
        if (documentIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.queryForList("SELECT document_id || ':' || reversal_seq || ':' || folio "
                + "FROM order_pos_credit_note_pdfs WHERE document_id IN (:ids)",
                new MapSqlParameterSource("ids", documentIds), String.class));
    }

    public static String availableKey(Long documentId, int reversalSeq, Long folio) {
        return documentId + ":" + reversalSeq + ":" + folio;
    }

    @Transactional(readOnly = true)
    public Optional<byte[]> read(Long documentId, int reversalSeq) {
        return jdbc.queryForList("SELECT content FROM order_pos_credit_note_pdfs WHERE document_id = :d "
                        + "AND reversal_seq = :s", new MapSqlParameterSource("d", documentId).addValue("s", reversalSeq),
                byte[].class).stream().findFirst();
    }
}
