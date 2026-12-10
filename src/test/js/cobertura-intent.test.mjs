import assert from "node:assert/strict";
import { webcrypto } from "node:crypto";
import { createFinancialIntent, pendingFinancialIntents } from "../../main/resources/static/js/utils/financial-intent.js";
import { recuperarPagosPendientes, registrarPagoConCobertura, permiteCoberturaAnterior } from "../../main/resources/static/js/utils/pago-cobertura.js";

const storage = new Map();
globalThis.sessionStorage = {
  getItem: key => storage.get(key) ?? null,
  setItem: (key, value) => storage.set(key, value),
  removeItem: key => storage.delete(key),
};
globalThis.window = { crypto: webcrypto, addEventListener() {}, removeEventListener() {} };
globalThis.document = {
  body: { append() {} },
  createElement() {
    const listeners = {};
    return {
      append() {}, remove() {}, setAttribute() {}, dataset: {},
      querySelector: () => ({ append() {}, dataset: {} }),
      addEventListener: (event, cb) => { listeners[event] = cb; },
      showModal() { this.returnValue = "confirmar"; listeners.close(); },
    };
  },
};
const panel = { isConnected: true, dataset: {} };
const alertas = { error() {}, warning() {}, success() {} };
const comando = { dniSocio: "97000002", modalidadInicio: "PERSONALIZADA", fechaInicioMembresia: "2026-12-08" };
const vistaPrevia = {
  vigente: () => true,
  actualizar: async () => ({ inicio: "2026-12-08", fin: "2027-01-06", monto: 18000, token: "t" }),
};
const respuesta = (body, status = 409) => Response.json(body, { status });
const previo = createFinancialIntent("pago", { ...comando, dniSocio: "otro" });
await registrarPagoConCobertura({
  slot: "pago", comando, panel, alertas, vistaPrevia,
  transport: async () => respuesta({ codigo: "COBERTURA_RETROACTIVA_SUPERPUESTA_SIN_ESCRITURA", message: "Conflicto" }),
});
assert.deepEqual(pendingFinancialIntents("pago").map(x => x.key), [previo]);
for (const body of [{ message: "identidad" }, { codigo: "OTRO", message: "conflicto" }]) {
  await recuperarPagosPendientes("pago", async () => respuesta(body), alertas, panel);
  assert.equal(pendingFinancialIntents("pago")[0].key, previo);
}
await recuperarPagosPendientes("pago", async () => { throw new Error("timeout"); }, alertas, panel);
assert.equal(pendingFinancialIntents("pago")[0].key, previo);
await recuperarPagosPendientes("pago", async () => respuesta({ codigo: "COBERTURA_RETROACTIVA_SUPERPUESTA_SIN_ESCRITURA", message: "Conflicto" }), alertas, panel);
assert.equal(pendingFinancialIntents("pago").length, 0);
const incierto = createFinancialIntent("pago", { ...comando, confirmacionImpacto: "original" });
let solicitudOriginal;
await recuperarPagosPendientes("pago", async (_ruta, options) => {
  solicitudOriginal = JSON.parse(options.body);
  throw new Error("respuesta perdida");
}, alertas, panel);
assert.equal(pendingFinancialIntents("pago")[0].key, incierto);
assert.equal(await permiteCoberturaAnterior(async () => respuesta({ coberturaRetroactivaCobroActual: false }, 200)), false);
await recuperarPagosPendientes("pago", async (_ruta, options) => {
  assert.deepEqual(JSON.parse(options.body), solicitudOriginal);
  return respuesta({ idPago: 42, estado: "PAGADO" }, 201);
}, alertas, panel);
assert.equal(pendingFinancialIntents("pago").length, 0);
const obsoleto = createFinancialIntent("pago", comando);
await recuperarPagosPendientes("pago", async () => respuesta({
  message: "impacto cambió", impacto: { inicio: "2026-12-08", fin: "2027-01-06", cambios: [], token: "nuevo" },
}), alertas, panel);
assert.equal(pendingFinancialIntents("pago").some(x => x.key === obsoleto), false);
assert.equal(await permiteCoberturaAnterior(async () => respuesta({ coberturaRetroactivaCobroActual: false }, 200)), false);
assert.equal(await permiteCoberturaAnterior(async () => respuesta({ coberturaRetroactivaCobroActual: true }, 200)), true);
assert.equal(await permiteCoberturaAnterior(async () => { throw new Error("red"); }), false);
console.log("cobertura-intent: rechazo específico, recuperación y capacidad verificados");
