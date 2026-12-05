-- Agregar columna idempotency_key para evitar gastos duplicados por doble submit o problemas de red.
ALTER TABLE public.gasto ADD COLUMN IF NOT EXISTS idempotency_key character varying(64);

-- Indice único parcial: permite valores NULL (gastos legados o directos sin key), pero garantiza unicidad estricta cuando está presente.
CREATE UNIQUE INDEX IF NOT EXISTS idx_gasto_idempotency_key ON public.gasto (idempotency_key) WHERE idempotency_key IS NOT NULL;
