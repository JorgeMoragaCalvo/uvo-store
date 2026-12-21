-- F6. El codigo con que el POS rechazo una venta (POS_ORDER), por ejemplo OUT_OF_STOCK. Una venta rechazada no esta
-- en el POS ni va a estarlo sola: deja de congelar el stock del producto (findProductsWithUnregisteredSales) y no
-- genera reversa. IDEMPOTENCY_CONFLICT es la excepcion: el POS si tiene algo con esa clave, y sigue congelandolo.
-- SIN_CODIGO: rechazada sin codigo, o antes de salir (las invariantes del contrato v1 seccion 7 no cuadraban).
ALTER TABLE outbox_messages ADD COLUMN pos_rejection_code VARCHAR(64);

-- Las ventas ya rechazadas: el codigo sale del texto del error ("Rechazado: HTTP 422 OUT_OF_STOCK: ...").
UPDATE outbox_messages
SET pos_rejection_code = COALESCE(substring(last_error from '^Rechazado: HTTP [0-9]+ ([A-Z_]+)'), 'SIN_CODIGO')
WHERE type = 'POS_ORDER'
  AND status = 'FAILED'
  AND last_error LIKE 'Rechazado: %';
