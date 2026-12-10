import assert from "node:assert/strict";
import { modalidadPredeterminada } from "../../main/resources/static/js/utils/pago-cobertura.js";

assert.equal(modalidadPredeterminada({ tieneMembresiaVigente: true }), "CONTINUAR");
assert.equal(modalidadPredeterminada({ tieneMembresiaVigente: false, ultimaMembresiaVencimiento: "2026-11-28" }), "CONTINUAR");
assert.equal(modalidadPredeterminada({ tieneMembresiaVigente: false, contratacionesFuturas: [{ idSm: 1 }] }), "CONTINUAR");
assert.equal(modalidadPredeterminada({ tieneMembresiaVigente: false, contratacionesFuturas: [] }), "HOY");
console.log("modalidad-predeterminada: vigente, vencida, futura y sin cobertura verificadas");
