ALTER TABLE pago
    ADD COLUMN registrado_en timestamptz,
    ADD COLUMN motivo_registro_tardio varchar(500),
    ADD COLUMN referencia_cobro varchar(120),
    ADD CONSTRAINT ck_pago_registro_tardio CHECK (
        (registrado_en IS NULL AND motivo_registro_tardio IS NULL AND referencia_cobro IS NULL)
        OR (registrado_en IS NOT NULL AND fecha IS NOT NULL AND command_actor IS NOT NULL
            AND motivo_registro_tardio IS NOT NULL AND btrim(motivo_registro_tardio) <> '')
    );

ALTER TABLE cambio_cobertura
    ADD COLUMN actor_admin varchar(255),
    ADD COLUMN motivo varchar(500),
    ADD COLUMN token_confirmado varchar(64) UNIQUE,
    DROP CONSTRAINT cambio_cobertura_operacion_check,
    ADD CONSTRAINT cambio_cobertura_operacion_check
        CHECK (operacion IN ('REEMPLAZO', 'REPROGRAMACION', 'RECONSTRUCCION', 'CORRECCION_RETRO')),
    ADD CONSTRAINT ck_cambio_cobertura_correccion CHECK (
        (operacion <> 'CORRECCION_RETRO' AND actor_admin IS NULL AND motivo IS NULL AND token_confirmado IS NULL)
        OR (operacion = 'CORRECCION_RETRO' AND actor_admin IS NOT NULL AND motivo IS NOT NULL
            AND btrim(motivo) <> '' AND token_confirmado IS NOT NULL)
    );

ALTER TABLE asistencia ADD COLUMN reserva_correccion boolean NOT NULL DEFAULT false;

-- NULL/false significa linaje histórico desconocido, no independencia inferida.
ALTER TABLE socio_membresia
    ADD COLUMN id_predecesor integer,
    ADD COLUMN dependencia_conocida boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT uq_socio_membresia_id_socio UNIQUE (id_sm, dni_socio),
    ADD CONSTRAINT fk_predecesor_mismo_socio FOREIGN KEY (id_predecesor, dni_socio)
        REFERENCES socio_membresia (id_sm, dni_socio),
    ADD CONSTRAINT ck_dependencia_conocida CHECK (
        id_predecesor IS NULL OR (dependencia_conocida AND dni_socio IS NOT NULL)),
    ADD CONSTRAINT ck_predecesor_distinto CHECK (id_predecesor IS NULL OR id_predecesor <> id_sm);

CREATE INDEX ix_socio_membresia_predecesor ON socio_membresia (id_predecesor);

CREATE FUNCTION verificar_ciclo_predecesor() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.id_predecesor IS NOT NULL THEN
        -- Las escrituras por API ya bloquean al socio; también serializar
        -- enlaces directos para que dos cambios simultáneos no formen ciclos.
        PERFORM pg_advisory_xact_lock(hashtextextended(NEW.dni_socio, 142024));
    END IF;
    IF NEW.id_predecesor IS NOT NULL AND EXISTS (
        WITH RECURSIVE ancestros AS (
            SELECT id_sm, id_predecesor FROM socio_membresia WHERE id_sm = NEW.id_predecesor
            UNION
            SELECT sm.id_sm, sm.id_predecesor FROM socio_membresia sm
                JOIN ancestros a ON sm.id_sm = a.id_predecesor
        )
        SELECT 1 FROM ancestros WHERE id_sm = NEW.id_sm
    ) THEN
        RAISE EXCEPTION 'La dependencia contractual no puede formar ciclos';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER tr_verificar_ciclo_predecesor BEFORE INSERT OR UPDATE OF id_predecesor
    ON socio_membresia FOR EACH ROW EXECUTE FUNCTION verificar_ciclo_predecesor();

ALTER TABLE cambio_cobertura
    ADD COLUMN dependencia_actualizada boolean NOT NULL DEFAULT false,
    ADD COLUMN dependencia_anterior_conocida boolean,
    ADD COLUMN dependencia_nueva_conocida boolean,
    ADD COLUMN predecesor_anterior integer REFERENCES socio_membresia(id_sm),
    ADD COLUMN predecesor_nuevo integer REFERENCES socio_membresia(id_sm),
    ADD CONSTRAINT ck_auditoria_dependencia CHECK (
        (NOT dependencia_actualizada AND dependencia_anterior_conocida IS NULL AND dependencia_nueva_conocida IS NULL
            AND predecesor_anterior IS NULL AND predecesor_nuevo IS NULL)
        OR (dependencia_actualizada AND dependencia_anterior_conocida IS NOT NULL AND dependencia_nueva_conocida IS NOT NULL
            AND (dependencia_anterior_conocida OR predecesor_anterior IS NULL)
            AND (dependencia_nueva_conocida OR predecesor_nuevo IS NULL))
    );
