ALTER TABLE socio ADD COLUMN identidad_cobertura bigint GENERATED ALWAYS AS IDENTITY UNIQUE;

ALTER TABLE socio_membresia
    ADD COLUMN version bigint NOT NULL DEFAULT 0,
    ADD COLUMN inicio_contratado date,
    ADD COLUMN fin_contratado date,
    ADD COLUMN duracion_contratada integer,
    ADD COLUMN nombre_plan_contratado varchar(255),
    ADD COLUMN tipo_contratado varchar(255),
    ADD COLUMN cupo_semanal_contratado integer,
    ADD COLUMN modalidad_inicio varchar(20),
    ADD CONSTRAINT ck_socio_membresia_contrato CHECK (
        (inicio_contratado IS NULL AND fin_contratado IS NULL AND duracion_contratada IS NULL
            AND modalidad_inicio IS NULL)
        OR (inicio_contratado IS NOT NULL AND fin_contratado IS NOT NULL
            AND duracion_contratada IS NOT NULL AND duracion_contratada > 0
            AND fin_contratado - inicio_contratado = duracion_contratada - 1
            AND modalidad_inicio IS NOT NULL)
    );

CREATE TABLE cambio_cobertura (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    id_sm integer NOT NULL REFERENCES socio_membresia(id_sm),
    id_pago integer NOT NULL REFERENCES pago(id_pago),
    operacion varchar(20) NOT NULL CHECK (operacion IN ('REEMPLAZO', 'REPROGRAMACION')),
    inicio_anterior date NOT NULL,
    fin_anterior date NOT NULL,
    inicio_nuevo date NOT NULL,
    fin_nuevo date NOT NULL,
    activo_nuevo boolean NOT NULL,
    registrado_en timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX ix_cambio_cobertura_socio_membresia ON cambio_cobertura(id_sm);
CREATE INDEX ix_cambio_cobertura_pago ON cambio_cobertura(id_pago);
