import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { webcrypto } from "node:crypto";

const source = await readFile("src/main/resources/static/js/utils/financial-intent.js");
const url = `data:text/javascript;base64,${source.toString("base64")}`;
const entries = new Map();
globalThis.sessionStorage = {
  getItem: key => entries.get(key) ?? null,
  setItem: (key, value) => entries.set(key, value),
  removeItem: key => entries.delete(key),
};
let confirmed = false;
globalThis.window = { crypto: webcrypto, confirm: () => confirmed };
const first = await import(url);
const command = { monto: 42, idMedioPago: 1 };
const key = first.beginFinancialIntent("gasto", command);
// Simulate an unknown HTTP result and a page/module reload.
const reload = await import(url + "#reload");
confirmed = true;
assert.equal(reload.beginFinancialIntent("gasto", command), key);
confirmed = false;
assert.equal(reload.beginFinancialIntent("gasto", { ...command, monto: 43 }), null);
confirmed = true;
const newKey = reload.beginFinancialIntent("gasto", { ...command, monto: 43 });
assert.notEqual(newKey, key);
assert.equal(reload.pendingFinancialIntents("gasto").length, 2);
reload.completeFinancialIntent("gasto", newKey);
assert.equal(reload.pendingFinancialIntents("gasto")[0].key, key);
reload.completeFinancialIntent("gasto", key);
assert.notEqual(reload.beginFinancialIntent("gasto", command), newKey);
const recoveryKey = reload.pendingFinancialIntents("gasto")[0].key;
let requests = [];
const alerts = { error() {}, success() {} };
await reload.offerPendingFinancialIntents("gasto", "/gastos", async (url, options) => {
  requests.push(JSON.parse(options.body));
  throw new Error("response lost");
}, alerts);
assert.equal(reload.pendingFinancialIntents("gasto")[0].key, recoveryKey);
await reload.offerPendingFinancialIntents("gasto", "/gastos", async (url, options) => {
  requests.push(JSON.parse(options.body));
  return { ok: true, json: async () => ({ activo: true }) };
}, alerts);
assert.deepEqual(requests[0], requests[1]);
assert.equal(requests[0].idempotencyKey, recoveryKey);
assert.equal(reload.pendingFinancialIntents("gasto").length, 0);
console.log("financial-intent: retry, reload, changed-command confirmation and completion passed");
