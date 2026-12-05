-- Agregar columna idempotency_key para evitar pagos duplicados por doble submit o problemas de red.
ALTER TABLE public.pago ADD COLUMN IF NOT EXISTS idempotency_key character varying(64);

-- Indice único parcial: permite valores NULL (pagos legados o directos sin key), pero garantiza unicidad estricta cuando está presente.
CREATE UNIQUE INDEX IF NOT EXISTS idx_pago_idempotency_key ON public.pago (idempotency_key) WHERE idempotency_key IS NOT NULL;
