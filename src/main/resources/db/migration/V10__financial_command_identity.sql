-- NULL identifies an operation created before command fingerprints existed.
ALTER TABLE public.pago ADD COLUMN command_fingerprint varchar(67);
ALTER TABLE public.pago ADD COLUMN command_actor varchar(255);
ALTER TABLE public.gasto ADD COLUMN command_fingerprint varchar(67);
ALTER TABLE public.gasto ADD COLUMN command_actor varchar(255);
