-- Contrato v2 seccion 9: una reversa total de una venta cuyo DTE todavia no se emitia lo cancela, y AlfozAPI avisa el
-- documento ANULADO sin tipo ni folio (solo el tipo previsto). V42 exigia tipo y folio a todo ANULADO, asi que ese aviso
-- terminaba en un 500. Ahora: EMITIDO lleva tipo y folio; ANULADO, o los dos o ninguno con el tipo previsto.

ALTER TABLE order_pos_documents DROP CONSTRAINT order_pos_documents_issued_has_folio;
ALTER TABLE order_pos_documents ADD CONSTRAINT order_pos_documents_issued_has_folio
    CHECK (status <> 'EMITIDO' OR (doc_type IS NOT NULL AND folio IS NOT NULL));
ALTER TABLE order_pos_documents ADD CONSTRAINT order_pos_documents_cancelled_shape
    CHECK (status <> 'ANULADO'
        OR (doc_type IS NOT NULL AND folio IS NOT NULL)
        OR (doc_type IS NULL AND folio IS NULL AND expected_type IS NOT NULL));
