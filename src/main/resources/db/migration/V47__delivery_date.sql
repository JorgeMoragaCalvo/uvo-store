-- El comprador elige el dia de entrega o de retiro (docs/plan-tienda-por-rubro.md, 6.4).
--
-- Cada metodo de envio decide si lo pide, y con que calendario: los dias de la semana en que entrega (un bit por
-- dia, de lunes = 1 a domingo = 64; 63 = lunes a sabado), los dias de preparacion, la hora de corte (despues de
-- ella, hoy ya no cuenta) y hasta cuantos dias adelante se puede elegir. Los metodos que ya existen no lo piden.
ALTER TABLE shipping_methods ADD COLUMN delivery_date_enabled BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE shipping_methods ADD COLUMN delivery_weekdays INTEGER NOT NULL DEFAULT 63;
ALTER TABLE shipping_methods ADD COLUMN delivery_lead_days INTEGER NOT NULL DEFAULT 1;
ALTER TABLE shipping_methods ADD COLUMN delivery_cutoff_time TIME;
ALTER TABLE shipping_methods ADD COLUMN delivery_window_days INTEGER NOT NULL DEFAULT 30;
ALTER TABLE shipping_methods ADD CONSTRAINT shipping_methods_delivery_calendar_valid CHECK (
    delivery_weekdays BETWEEN 0 AND 127
    AND delivery_lead_days BETWEEN 0 AND 365
    AND delivery_window_days BETWEEN 0 AND 365);

-- Los dias en que la tienda no entrega ni atiende retiros (feriados, vacaciones). Valen para todos sus metodos.
CREATE TABLE delivery_closed_dates (
    id BIGSERIAL PRIMARY KEY,
    store_id BIGINT NOT NULL REFERENCES stores(id),
    closed_on DATE NOT NULL,
    created_at TIMESTAMPTZ,
    CONSTRAINT delivery_closed_dates_store_id_closed_on_key UNIQUE (store_id, closed_on)
);

-- El dia que eligio el comprador; null si su metodo no lo pide. El panel filtra las ordenes por este dia.
ALTER TABLE orders ADD COLUMN delivery_date DATE;
CREATE INDEX orders_store_id_delivery_date_idx ON orders (store_id, delivery_date) WHERE delivery_date IS NOT NULL;
