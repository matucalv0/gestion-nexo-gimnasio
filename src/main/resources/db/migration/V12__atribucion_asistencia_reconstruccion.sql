ALTER TABLE socio_membresia ADD CONSTRAINT uq_contrato_socio UNIQUE (dni_socio, id_sm);

ALTER TABLE asistencia
    ADD COLUMN id_sm integer,
    ADD CONSTRAINT fk_asistencia_contrato_socio FOREIGN KEY (dni, id_sm)
        REFERENCES socio_membresia(dni_socio, id_sm) DEFERRABLE INITIALLY DEFERRED,
    ADD CONSTRAINT ck_asistencia_atribuida_valida CHECK (id_sm IS NULL OR estado_asistencia IS NOT DISTINCT FROM 'VALIDA');

CREATE INDEX ix_asistencia_contrato ON asistencia(id_sm) WHERE id_sm IS NOT NULL;

ALTER TABLE cambio_cobertura DROP CONSTRAINT cambio_cobertura_operacion_check;
ALTER TABLE cambio_cobertura ADD CONSTRAINT cambio_cobertura_operacion_check
    CHECK (operacion IN ('REEMPLAZO', 'REPROGRAMACION', 'RECONSTRUCCION'));
