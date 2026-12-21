-- S12, contrato v2 seccion 8.1. El RUT que el comprador puede dar en el checkout para que su boleta salga a su nombre
-- en vez de a consumidor final. Opcional. Se guarda normalizado (12345678-5) por ChileanRut; el CHECK es el cinturon,
-- igual que store_settings.legal_tax_id (V35).
--
-- Es un dato personal: solo viaja al POS en el bloque "buyer" de la venta y se muestra en el panel. No va al
-- seguimiento publico, ni a los logs, ni a los mensajes de error.
ALTER TABLE orders ADD COLUMN buyer_tax_id VARCHAR(12);
ALTER TABLE orders ADD CONSTRAINT orders_buyer_tax_id_valid
    CHECK (buyer_tax_id IS NULL OR buyer_tax_id ~ '^[0-9]{7,8}-[0-9K]$');
