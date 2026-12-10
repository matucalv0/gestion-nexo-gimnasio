import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { existsSync } from "node:fs";
import { mkdtemp, readFile, rm } from "node:fs/promises";
import { createServer } from "node:http";
import { join, resolve } from "node:path";
import { setTimeout as pause } from "node:timers/promises";

const root = resolve("src/main/resources/static");
const server = createServer(async (req, res) => {
  if (req.url === "/") {
    res.writeHead(200, { "content-type": "text/html" }).end(`<!doctype html><html lang="es"><head></head><body>
      <form><label for="fecha">Inicio</label><input id="fecha" type="date" min="2026-12-05" max="2026-12-20" value="2026-12-10">
      <input id="oculto" type="date" hidden disabled><button type="submit">Guardar</button></form>
      <script type="module">import { iniciarDatepickers } from '/js/ui/datepicker.js'; iniciarDatepickers();</script></body></html>`);
    return;
  }
  const path = req.url === "/js/ui/datepicker.js" ? "js/ui/datepicker.js" : req.url === "/css/datepicker.css" ? "css/datepicker.css" : null;
  if (!path) { res.writeHead(404).end(); return; }
  res.writeHead(200, { "content-type": path.endsWith(".js") ? "text/javascript" : "text/css" }).end(await readFile(join(root, path)));
});
await new Promise(resolve => server.listen(0, "127.0.0.1", resolve));
const profile = await mkdtemp(join(process.env.TEMP || process.env.TMP || "/tmp", "nexo-datepicker-"));
const exe = [process.env.NEXO_TEST_BROWSER, join(process.env.ProgramFiles ?? "", "Google/Chrome/Application/chrome.exe"),
  join(process.env["ProgramFiles(x86)"] ?? "", "Microsoft/Edge/Application/msedge.exe"), "/usr/bin/chromium"].find(p => p && existsSync(p));
assert.ok(exe, "Chromium no encontrado");
const browser = spawn(exe, ["--headless=new", "--remote-debugging-port=0", `--user-data-dir=${profile}`,
  "--disable-background-networking", "--no-first-run", "--no-default-browser-check", "--no-proxy-server", "about:blank"], { stdio: "ignore" });
async function wait(fn) { for (let i = 0; i < 150; i++) { if (await fn()) return; await pause(100); } throw Error("Timeout"); }
let ws;
try {
  const active = join(profile, "DevToolsActivePort");
  await wait(() => existsSync(active));
  const port = Number((await readFile(active, "utf8")).split(/\r?\n/)[0]);
  const tabs = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json();
  ws = new WebSocket(tabs.find(t => t.type === "page").webSocketDebuggerUrl);
  await new Promise((resolve, reject) => { ws.addEventListener("open", resolve, { once: true }); ws.addEventListener("error", reject, { once: true }); });
  let id = 0; const callbacks = new Map();
  const cdp = (method, params = {}) => new Promise((resolve, reject) => {
    const n = ++id; callbacks.set(n, { resolve, reject }); ws.send(JSON.stringify({ id: n, method, params }));
  });
  ws.addEventListener("message", ({ data }) => {
    const e = JSON.parse(data); const cb = callbacks.get(e.id);
    if (cb) { callbacks.delete(e.id); e.error ? cb.reject(Error(e.error.message)) : cb.resolve(e.result); }
  });
  async function evaluate(expression) {
    const r = await cdp("Runtime.evaluate", { expression, awaitPromise: true, returnByValue: true });
    if (r.exceptionDetails) throw Error(r.result.description);
    return r.result.value;
  }
  await cdp("Page.enable"); await cdp("Runtime.enable");
  await cdp("Emulation.setDeviceMetricsOverride", { width: 390, height: 800, deviceScaleFactor: 1, mobile: true });
  await cdp("Page.navigate", { url: `http://127.0.0.1:${server.address().port}/` });
  await wait(() => evaluate("document.querySelectorAll('.nexo-fecha-boton').length === 2"));
  assert.equal(await evaluate("document.querySelector('#oculto').closest('.nexo-fecha').hidden"), true);
  await evaluate("window.eventos=[]; fecha.addEventListener('input',()=>eventos.push('input')); fecha.addEventListener('change',()=>eventos.push('change')); document.querySelector('.nexo-fecha-boton').click()");
  assert.equal(await evaluate("document.querySelector('[aria-label=\"4 de Diciembre de 2026\"]').disabled"), true);
  assert.equal(await evaluate("document.querySelector('[aria-label=\"21 de Diciembre de 2026\"]').disabled"), true);
  assert.equal(await evaluate("(()=>{let r=document.querySelector('.nexo-calendario').getBoundingClientRect();return r.left>=0&&r.right<=innerWidth})()"), true);
  await evaluate("document.querySelector('[aria-label=\"15 de Diciembre de 2026\"]').click()");
  assert.equal(await evaluate("fecha.value"), "2026-12-15");
  assert.deepEqual(await evaluate("eventos"), ["input", "change"]);
  await evaluate("fecha.min='2026-12-18'; document.querySelector('.nexo-fecha-boton').click()");
  assert.equal(await evaluate("document.querySelector('[aria-label=\"17 de Diciembre de 2026\"]').disabled"), true);
  await evaluate("document.querySelector('.nexo-calendario-acciones button').click()");
  assert.equal(await evaluate("fecha.value"), "");
  await evaluate("oculto.hidden=false; oculto.disabled=false; document.body.insertAdjacentHTML('beforeend','<input id=\"dinamico\" type=\"date\">')");
  await wait(() => evaluate("document.querySelectorAll('.nexo-fecha-boton').length === 3 && !oculto.closest('.nexo-fecha').hidden"));
  console.log("datepicker: Chromium, límites dinámicos, eventos ISO, limpieza y campos dinámicos OK");
} finally {
  ws?.close(); browser.kill(); server.close(); await pause(500);
  await rm(profile, { recursive: true, force: true }).catch(() => {});
}
