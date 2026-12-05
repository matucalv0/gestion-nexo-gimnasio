import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { createInterface } from "node:readline";
import vm from "node:vm";

const lines = createInterface({ input: process.stdin })[Symbol.asyncIterator]();
const source = (path) => readFileSync(`src/main/resources/static/js/${path}`, "utf8")
  .replace(/^import .*;\r?$/gm, "").replace(/^export /gm, "");

async function flow(page, slot, setup, invoke) {
  const storage = new Map();
  const errors = [];
  const successes = [];
  const writes = [];
  const element = { value: "", classList: { add() {}, contains: () => true }, reset() {} };
  element.querySelector = () => element;
  const context = vm.createContext({
    window: { confirm: () => true, crypto: { randomUUID }, addEventListener() {}, removeEventListener() {} },
    sessionStorage: { getItem: k => storage.get(k), setItem: (k, v) => storage.set(k, v), removeItem: k => storage.delete(k) },
    checkAuth() {},
    document: {
      getElementById: id => id === "modalidadRenovacion" ? { value: "HOY" } : element,
      querySelector: () => element,
      body: { append() {} },
      createElement(tag) {
        assert.equal(tag, "dialog");
        return {
          returnValue: "reintentar",
          setAttribute() {},
          remove() {},
          addEventListener(type, handler) { assert.equal(type, "close"); this.onClose = handler; },
          showModal() { this.onClose(); },
        };
      },
    },
    medioPago: { value: "9001" }, tipoDetalle: { value: "" }, empleado: { value: "99999999" },
    buscarSocio: element, resultadosSocio: element, pagoForm: element, gastoForm: element,
    categoria: { value: "INSUMOS" }, monto: { value: "42" }, descripcion: { value: "Review" },
    Alerta: { error: text => errors.push(text), warning: text => errors.push(text), success: text => successes.push(text) },
    console: { error() {} }, setTimeout() {},
    async authFetch(path, options) {
      const body = options?.body;
      process.stdout.write(JSON.stringify({ path, body }) + "\n");
      const reply = JSON.parse((await lines.next()).value);
      if (body !== undefined && path !== "/pagos/vista-previa-cobertura") {
        writes.push(JSON.parse(body));
        assert.equal(reply.status, 201, reply.body);
        if (writes.length === 1) throw new Error("synthetic response loss after commit");
      }
      return { ok: reply.status < 300, status: reply.status, json: async () => JSON.parse(reply.body) };
    }
  });
  vm.runInContext(source("utils/financial-intent.js"), context);
  vm.runInContext(source("utils/date-utils.js"), context);
  vm.runInContext(source("utils/pago-cobertura.js"), context);
  vm.runInContext(source(`pages/${page}.js`) + "\n" + setup, context);
  await vm.runInContext(invoke, context);
  assert.equal(writes.length, 1);
  assert.equal(errors.length, 1);
  const [pending] = JSON.parse(storage.get(`nexo.financial-intent.${slot}`));
  assert.deepEqual({ ...JSON.parse(pending.command), idempotencyKey: pending.key }, writes[0]);
  await vm.runInContext(invoke, context);
  assert.equal(writes.length, 2);
  assert.deepEqual(writes[1], writes[0]);
  assert.equal(storage.size, 0);
  assert.equal(successes.length, 1);
}

try {
  await flow("registrar-pago", "pago",
    "detalles = [{idProducto: 9901, cantidad: 1}]; renderDetalles = calcularTotales = onTipoDetalleChange = () => {};",
    "registrarPago({preventDefault(){}})");
  await flow("registrar-gasto", "gasto", "", "registrarGasto({preventDefault(){}})");
  await flow("socio-detalle", "renovacion.99999991",
    "membresiaActual = {nombre:'synthetic', idMembresia:9001, precioSugerido:100};",
    "renovarMembresia('99999991')");
  process.stdout.write('{"done":true}\n');
} finally {
  await lines.return();
  process.stdin.destroy();
}
