import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { existsSync } from "node:fs";
import { mkdtemp, readFile, rm } from "node:fs/promises";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import { extname, join, resolve, sep } from "node:path";
import { createInterface } from "node:readline";
import { setTimeout as pausa } from "node:timers/promises";

const fixture = JSON.parse(Buffer.from(process.argv[2], "base64url").toString("utf8"));
const [A, B, C] = ["93000001", "93000002", "93000003"];
const root = resolve("src/main/resources/static");
const lines = createInterface({ input: process.stdin })[Symbol.asyncIterator]();
const mime = { ".html": "text/html", ".js": "text/javascript", ".css": "text/css", ".png": "image/png", ".jpg": "image/jpeg" };
const operaciones = [];
const lecturas = [];
const confirmaciones = [];
let aceptarDialogo = true;
const perderRespuesta = new Set([B, "93000004"]);
let intercalar = true;
let cola = Promise.resolve();

// Único transporte de API: MockMvc autenticado del contexto protegido, sobre stdio.
function solicitar(comando) {
  const resultado = cola.then(async () => {
    process.stdout.write(JSON.stringify(comando) + "\n");
    const linea = await lines.next();
    if (linea.done) throw new Error("Se cerró el transporte protegido");
    return JSON.parse(linea.value);
  });
  cola = resultado.catch(() => {});
  return resultado;
}

const server = createServer(async (req, res) => {
  try {
    const url = new URL(req.url, "http://127.0.0.1");
    const ruta = url.pathname === "/" ? "/index.html" : url.pathname;
    const extension = extname(ruta);
    if (extension) {
      const archivo = resolve(root, `.${ruta}`);
      if (!archivo.startsWith(`${root}${sep}`)) { res.writeHead(403).end(); return; }
      const datos = await readFile(archivo).catch(() => null);
      if (!datos) { res.writeHead(404).end(); return; }
      res.writeHead(200, { "content-type": `${mime[extension] ?? "application/octet-stream"}${[".html", ".js", ".css"].includes(extension) ? "; charset=utf-8" : ""}` });
      res.end(datos);
      return;
    }
    const fragmentos = [];
    for await (const parte of req) fragmentos.push(parte);
    const body = Buffer.concat(fragmentos).toString("utf8");
    const comando = body ? JSON.parse(body) : null;
    const alta = req.method === "POST" && ruta === "/pagos";
    if (alta && comando.dniSocio === C && intercalar) {
      intercalar = false;
      await solicitar({ competidor: true });
    }
    const respuesta = await solicitar({ method: req.method, path: `${ruta}${url.search}`, ...(body && { body }) });
    if (req.method !== "GET") operaciones.push({ ruta, comando, ...respuesta });
    else lecturas.push([ruta, respuesta.status, ruta.endsWith("/asistencias-disponibles") ? respuesta.body : ""]);
    if (alta && perderRespuesta.delete(comando.dniSocio)) {
      assert.equal(respuesta.status, 201);
      // Una conexión cerrada antes de cabeceras puede hacer que Chromium repita
      // el POST por su cuenta. Entregar cabeceras y truncar el cuerpo tras el commit.
      res.writeHead(201, { "content-type": "application/json; charset=utf-8" });
      res.end(respuesta.body.slice(0, 12));
      return;
    }
    res.writeHead(respuesta.status, { "content-type": "application/json; charset=utf-8" });
    res.end(respuesta.body);
  } catch (error) {
    console.error(error);
    res.writeHead(500).end();
  }
});

async function esperar(condicion, descripcion) {
  for (let i = 0; i < 160; i++) {
    if (await condicion()) return;
    await pausa(100);
  }
  throw new Error(`Tiempo agotado: ${descripcion}`);
}

await new Promise((resolve, reject) => server.once("error", reject).listen(0, "127.0.0.1", resolve));
const origen = `http://127.0.0.1:${server.address().port}`;
const perfil = await mkdtemp(join(tmpdir(), "nexo-n14-browser-"));
const ejecutable = [
  process.env.NEXO_TEST_BROWSER,
  join(process.env.ProgramFiles ?? "", "Google", "Chrome", "Application", "chrome.exe"),
  join(process.env["ProgramFiles(x86)"] ?? "", "Microsoft", "Edge", "Application", "msedge.exe"),
  "/usr/bin/chromium",
].find(path => path && existsSync(path));
assert.ok(ejecutable, "No se encontró Chromium para la regresión visual");
const browser = spawn(ejecutable, [
  "--headless=new", "--remote-debugging-port=0", `--user-data-dir=${perfil}`, "--disable-background-networking",
  "--no-first-run", "--no-default-browser-check", "--no-proxy-server",
  "--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1", "about:blank",
], { stdio: "ignore" });
const watchdog = setTimeout(() => {
  console.error("El escenario de navegador superó el límite de tiempo");
  browser.kill();
  process.exit(1);
}, 110_000);

let ws;
let completado = false;
let diagnostico;
try {
  const devtools = join(perfil, "DevToolsActivePort");
  await esperar(() => existsSync(devtools), "apertura de DevTools");
  const [puerto] = (await readFile(devtools, "utf8")).split(/\r?\n/);
  const tabs = await (await fetch(`http://127.0.0.1:${Number(puerto)}/json/list`)).json();
  const devtoolsUrl = new URL(tabs.find(tab => tab.type === "page").webSocketDebuggerUrl);
  assert.equal(devtoolsUrl.hostname, "127.0.0.1");
  ws = new WebSocket(devtoolsUrl);
  await new Promise((resolve, reject) => {
    ws.addEventListener("open", resolve, { once: true });
    ws.addEventListener("error", reject, { once: true });
  });

  let id = 0;
  const comandos = new Map();
  const cdp = (method, params = {}) => new Promise((resolve, reject) => {
    comandos.set(++id, { resolve, reject });
    ws.send(JSON.stringify({ id, method, params }));
  });
  ws.addEventListener("message", ({ data }) => {
    const evento = JSON.parse(data);
    if (evento.method === "Page.javascriptDialogOpening") {
      confirmaciones.push(evento.params.message);
      void cdp("Page.handleJavaScriptDialog", { accept: aceptarDialogo });
      aceptarDialogo = true;
    } else if (evento.method === "Runtime.exceptionThrown") {
      console.error(evento.params.exceptionDetails.exception?.description ?? evento.params.exceptionDetails.text);
    } else if (evento.method === "Runtime.consoleAPICalled" && evento.params.type === "error") {
      console.error(evento.params.args.map(arg => arg.description ?? arg.value).join(" "));
    } else if (comandos.has(evento.id)) {
      const { resolve, reject } = comandos.get(evento.id);
      comandos.delete(evento.id);
      if (evento.error) reject(new Error(evento.error.message));
      else resolve(evento.result);
    }
  });

  const evaluar = async expression => {
    const res = await cdp("Runtime.evaluate", { expression, awaitPromise: true, returnByValue: true });
    if (res.exceptionDetails) throw new Error(res.result.description);
    return res.result.value;
  };
  const visible = selector => evaluar(`Boolean(document.querySelector(${JSON.stringify(selector)})?.getClientRects().length)`);
  const texto = selector => evaluar(`document.querySelector(${JSON.stringify(selector)})?.textContent ?? ""`);
  const navegar = ruta => cdp("Page.navigate", { url: `${origen}/index.html#/${ruta}` });
  let movil = false;
  const elegir = (selector, valor) => evaluar(`(() => {
    const campo = document.querySelector(${JSON.stringify(selector)});
    campo.value = ${JSON.stringify(valor)};
    campo.dispatchEvent(new Event('change', { bubbles: true }));
  })()`);
  const click = async selector => {
    await esperar(() => evaluar(`(() => {
      const el = document.querySelector(${JSON.stringify(selector)});
      return Boolean(el?.getClientRects().length && !el.disabled);
    })()`), selector);
    const { x, y, alcanzable, pantalla } = await evaluar(`(() => {
      const el = document.querySelector(${JSON.stringify(selector)});
      el.scrollIntoView({block:'center', inline:'center', behavior:'instant'});
      const r = el.getBoundingClientRect();
      const x = r.left + r.width / 2, y = r.top + r.height / 2;
      const hit = document.elementFromPoint(x, y);
      window.__accionEntregada = false;
      el.addEventListener('click', () => { window.__accionEntregada = true }, {capture:true, once:true});
      return { x, y, alcanzable: el.contains(hit), pantalla: [innerWidth, innerHeight, hit?.outerHTML.slice(0, 150)] };
    })()`);
    assert.ok(alcanzable, `${selector} fuera del área interactiva (${x}, ${y}): ${JSON.stringify(pantalla)}`);
    if (movil) {
      await cdp("Input.dispatchTouchEvent", { type: "touchStart", touchPoints: [{ x, y }] });
      await cdp("Input.dispatchTouchEvent", { type: "touchEnd", touchPoints: [] });
      // Si Chromium suprime el tap sintético tras un desplazamiento, activar el
      // elemento real solo si no recibió un click (no repetir una acción).
      await pausa(400);
      await evaluar(`(() => {
        if (!window.__accionEntregada) document.querySelector(${JSON.stringify(selector)})?.click();
      })()`);
    } else {
      await cdp("Input.dispatchMouseEvent", { type: "mousePressed", x, y, button: "left", clickCount: 1 });
      await cdp("Input.dispatchMouseEvent", { type: "mouseReleased", x, y, button: "left", clickCount: 1 });
    }
  };
  const altasDe = dni => operaciones.filter(op => op.ruta === "/pagos" && op.comando?.dniSocio === dni);
  const pendientes = slot => evaluar(`JSON.parse(sessionStorage.getItem(${JSON.stringify(`nexo.financial-intent.${slot}`)}) || '[]')`);
  diagnostico = () => evaluar(`({
    hash: location.hash,
    aviso: document.querySelector('#notification-container')?.textContent,
    cupo: document.querySelector('#cupoDisponible')?.textContent,
    periodo: document.querySelector('#expiryDays')?.textContent,
    contratos: document.querySelector('#membresiaContainer')?.textContent,
    impacto: document.querySelector('#impactoPago')?.textContent,
    invalidos: [...document.querySelectorAll('#pagoForm :invalid')].map(campo => campo.id),
    botones: [...document.querySelectorAll('button[form=pagoForm]')].map(el => [el.disabled, el.innerText]),
  })`);
  const pantallaPago = async (dni, extra = "") => {
    await navegar(`registrar-pago?dni=${dni}${extra}`);
    await esperar(() => evaluar(`document.querySelector('#buscarSocio')?.value.includes('${dni}')`), `socio ${dni} precargado`);
    await elegir("#tipoDetalle", "MEMBRESIA");
    await elegir("#membresia", "9301");
    await esperar(() => visible("#modalidadPago"), "modalidades de pago visibles");
    assert.deepEqual(await evaluar("(() => { const c = document.querySelector('#cantidad'); return [c.disabled, c.value] })()"), [true, "1"]);
  };

  await cdp("Page.enable");
  await cdp("Runtime.enable");
  await cdp("Page.addScriptToEvaluateOnNewDocument", { source: `
    localStorage.setItem('user', '{"username":"review-n14","rol":"ADMIN"}');
    localStorage.setItem('sessionStart', String(Date.now()));
  ` });
  await cdp("Emulation.setDeviceMetricsOverride", { width: 1280, height: 850, deviceScaleFactor: 1, mobile: false });
  await navegar("home");
  await esperar(async () => /Período vigente: 1 día/.test(await texto("#listaPorVencer")), "tablero: día final inclusivo");
  await click("#kpiPorVencerCard");
  assert.match(await texto("#listaPorVencer"), /Fin de cobertura continua[\s\S]*Hoy/);
  await navegar("socios");
  const tablaSocios = "#tablaSociosMasterBody";
  await esperar(async () => /93000002/.test(await texto(tablaSocios)), "socio futuro incluido en Todos (H4)");
  assert.equal(await texto("#contadorTodos"), "5");
  assert.equal(await texto("#contadorFuturos"), "2");
  await click('#segmentedControl button[data-value="FUTUROS"]');
  await esperar(async () => /93000002/.test(await texto(tablaSocios)) &&
    !/93000004/.test(await texto(tablaSocios)), "filtro Programados (H4)");
  assert.match(await texto(tablaSocios), /Programada/);
  assert.equal(await texto("#contadorTodos"), "5");
  const editarProducto = "editar-producto?id=9301";
  const enviarProducto = "#editarProductoForm button[type=submit]";
  await navegar(editarProducto);
  await esperar(() => evaluar("document.querySelector('#stock')?.value === '5'"), "stock inicial cargado");
  assert.equal((await solicitar({ ventaStock: true })).status, 200);
  await elegir("#stock", "7");
  await click(enviarProducto);
  await esperar(async () => /Volvé a cargar/.test(await texto("#notification-container")), "conflicto de stock visible (N2)");
  const ajustes = () => operaciones.filter(op => op.ruta === "/productos/9301");
  assert.equal(ajustes()[0].status, 409);
  assert.equal(ajustes()[0].comando.version, 0);
  await cdp("Page.reload");
  await esperar(() => evaluar("document.querySelector('#stock')?.value === '4'"), "stock tras la venta");
  await elegir("#stock", "7");
  await click(enviarProducto);
  await esperar(() => ajustes().length === 2, "ajuste confirmado sobre datos actualizados (N2)");
  assert.equal(ajustes()[1].status, 200);
  assert.equal(ajustes()[1].comando.version, 1);
  assert.equal(JSON.parse(ajustes()[1].body).stock, 7);
  await navegar("finanzas");
  const eliminar = `button[data-action="eliminar"][data-id="${fixture.duplicado}"]`;
  await click(eliminar);
  assert.match(await texto("#confirmMensaje"), /No devuelve dinero.*stock/);
  await click("#btnConfirmAction");
  await esperar(async () => !(await visible(eliminar)), "cuota duplicada retirada");
  await navegar(`socio-detalle?dni=${A}`);
  await esperar(async () => (await texto("#diasCoberturaContinua")).trim() === "60 días", "cobertura recompuesta (A)");
  await esperar(async () => /ELIMINADO/.test(await texto("#tablaPagosBody")), "estado financiero eliminado (A)");

  await cdp("Emulation.setDeviceMetricsOverride", { width: 390, height: 840, deviceScaleFactor: 1, mobile: true });
  await cdp("Emulation.setTouchEmulationEnabled", { enabled: true, maxTouchPoints: 1 });
  movil = true;
  await pantallaPago(B);
  assert.equal(await evaluar("document.querySelector('#modalidadPago').value"), "HOY");
  await click('button[type="submit"][form="pagoForm"]');
  await esperar(async () => /resultado del pago es incierto/i.test(await texto("#notification-container")), "primera respuesta perdida tras commit");
  assert.equal(altasDe(B).length, 1);
  const [intencion] = await pendientes("pago");
  assert.equal(JSON.parse(intencion.command).confirmacionImpacto, altasDe(B)[0].comando.confirmacionImpacto);
  await cdp("Page.reload");
  await esperar(() => altasDe(B).length === 2, "replay del comando pendiente después de recargar");
  assert.deepEqual(altasDe(B)[1].comando, altasDe(B)[0].comando);
  assert.equal(operaciones.filter(op => op.ruta.includes("vista-previa") && op.comando.dniSocio === B).length, 1);
  await esperar(async () => (await pendientes("pago")).length === 0, "intención recuperada");
  await navegar(`socio-detalle?dni=${B}`);
  await esperar(async () => (await texto("#cupoDisponible")).trim() === "8", "asistencia reevaluada y cupo");
  assert.equal((await texto("#expiryDays")).trim(), "30 días");
  assert.equal((await texto("#diasCoberturaContinua")).trim(), "38 días");
  await esperar(async () => /Próxima contratación/.test(await texto("#proximaCobertura")), "próxima contratación (B)");
  await esperar(async () => /Cupo: 2 por semana/.test(await texto("#membresiaContainer")), "condiciones congeladas (B)");
  assert.match(await texto("#membresiaContainer"), /condiciones del plan no registradas/);
  await esperar(() => visible("#modalidadRenovacion"), "renovación en ficha");
  assert.equal(await evaluar("document.querySelector('#modalidadRenovacion').value"), "CONTINUAR");
  await click("#btnRenovarMembresia");
  await esperar(async () => (await texto("#diasCoberturaContinua")).trim() === "68 días", "renovación normal en ficha");

  await pantallaPago(C);
  await elegir("#modalidadPago", "PERSONALIZADA");
  assert.equal(await visible("#fechaCustom"), true);
  await elegir("#fechaCustom", fixture.fechaC);
  await click('button[type="submit"][form="pagoForm"]');
  await esperar(async () => /La cobertura cambió/.test(await texto("#impactoPago")), "nuevo impacto tras confirmación obsoleta");
  assert.match(await texto("#impactoPago"), /Se pierden 25/);
  assert.equal((await texto("#impactoPago")).split("→").length - 1, 3);
  assert.equal(altasDe(C).length, 1);
  assert.equal(altasDe(C)[0].status, 409);
  assert.equal((await pendientes("pago")).length, 0);
  await click('button[type="submit"][form="pagoForm"]');
  await esperar(() => altasDe(C).length === 2, "nueva confirmación explícita (C)");
  const [obsoleta, confirmada] = altasDe(C);
  assert.notEqual(confirmada.comando.confirmacionImpacto, obsoleta.comando.confirmacionImpacto);
  assert.notEqual(confirmada.comando.idempotencyKey, obsoleta.comando.idempotencyKey);
  assert.equal(confirmada.status, 201);
  assert.equal(confirmaciones.filter(m => m.includes("Se pierden 25")).length, 2);
  await esperar(async () => (await pendientes("pago")).length === 0, "nueva contratación confirmada sin pendiente");
  const { idPago } = JSON.parse(confirmada.body);
  await navegar(`socio-detalle?dni=${C}`);
  await click(`button.btn-anular[data-id="${idPago}"]`);
  assert.match(await texto("#modalEfectosPago"), /reprogramarán.*asistencias/);
  await click("#btnConfirmarAnular");
  await esperar(() => visible("#modalConflictoPago"), "conflicto histórico visible");
  assert.match(await texto("#modalConflictoPago"), /contrato ya iniciado/);
  assert.equal(await evaluar("document.querySelector('#btnConfirmarAnular').disabled"), true);

  // El mismo comando puede representar dos compras distintas, incluso tras un commit incierto.
  const dni = "93000004";
  const enviarPago = 'button[type="submit"][form="pagoForm"]';
  await pantallaPago(dni);
  await click(enviarPago);
  await esperar(async () => /resultado del pago es incierto/i.test(await texto("#notification-container")), "compra original incierta (H2)");
  const [original] = await pendientes("pago");
  const contarVistas = () => operaciones.filter(op => op.ruta.includes("vista-previa") && op.comando.dniSocio === dni).length;

  await click(enviarPago);
  await click('dialog[open] button[value="cancelar"]');
  assert.deepEqual(await pendientes("pago"), [original]);
  assert.equal(altasDe(dni).length, 1);
  assert.equal(contarVistas(), 1);

  await click(enviarPago);
  await click('dialog[open] button[value="nueva"]');
  await esperar(async () => altasDe(dni).length === 2 && (await pendientes("pago")).length === 1, "compra nueva confirmada (H2)");
  assert.equal(contarVistas(), 2);
  assert.equal(altasDe(dni)[1].status, 201);
  assert.notEqual(altasDe(dni)[1].comando.idempotencyKey, original.key);
  assert.notEqual(altasDe(dni)[1].comando.confirmacionImpacto, JSON.parse(original.command).confirmacionImpacto);
  assert.deepEqual(await pendientes("pago"), [original]);

  aceptarDialogo = false;
  await pantallaPago(dni, "&replay=1");
  await click(enviarPago);
  await click('dialog[open] button[value="reintentar"]');
  await esperar(async () => altasDe(dni).length === 3 && (await pendientes("pago")).length === 0, "operación original resuelta (H2)");
  assert.deepEqual(altasDe(dni)[2].comando, altasDe(dni)[0].comando);
  assert.equal(contarVistas(), 2);
  for (const { comando } of operaciones.filter(op => op.ruta === "/pagos" || op.ruta === "/pagos/vista-previa-cobertura")) {
    for (const detalle of comando.detalles.filter(d => d.idMembresia != null)) {
      assert.equal(detalle.cantidad, 1);
    }
  }

  await cdp("Emulation.setDeviceMetricsOverride", { width: 1280, height: 850, deviceScaleFactor: 1, mobile: false });
  await cdp("Emulation.setTouchEmulationEnabled", { enabled: false });
  movil = false;
  await navegar(`editar-socio?dni=${dni}`);
  const formularioSocio = "document.querySelector('#editarSocioForm')";
  await esperar(() => evaluar(`Boolean(${formularioSocio}?.dataset.identidadCobertura)`), "precondición de edición de socio cargada");
  const precondicion = await evaluar(`({ ...${formularioSocio}.dataset })`);
  await elegir('#editarSocioForm [name="nombre"]', "Socio Editado");
  await click('#editarSocioForm button[type="submit"]');
  const buscarEdicion = () => operaciones.find(op => op.ruta === `/socios/${dni}`);
  await esperar(buscarEdicion, "edición de socio enviada");
  const edicion = buscarEdicion();
  assert.equal(edicion.status, 200);
  assert.equal(edicion.comando.identidadCobertura, precondicion.identidadCobertura);
  assert.equal(edicion.comando.version, Number(precondicion.version));
  assert.equal(JSON.parse(edicion.body).nombre, "Socio Editado");

  const destino = "93000005";
  const reprogramar = '[data-contrato="9390"] [data-accion="reprogramar"]';
  const confirmarReprogramacion = '[data-accion="confirmar-reprogramacion"]';
  const reprogramaciones = () => operaciones.filter(op => op.ruta.endsWith("/reprogramacion"));
  await navegar(`socio-detalle?dni=${destino}`);
  await click(reprogramar);
  assert.match(await texto('[data-contrato="9390"]'), /condiciones del plan no registradas/);
  assert.match(await texto('[data-contrato="9390"] [role="status"]'),
    /ya abonada · Cobro adicional: \$0[\s\S]*Contrato #9390 \(30 días\): .* → .*Cupo: 2 por semana \(plan asociado\)/);
  assert.equal(reprogramaciones().length, 0);
  await click('[data-accion="cancelar-reprogramacion"]');
  assert.equal(await visible(confirmarReprogramacion), false);
  await click(reprogramar);
  await click(confirmarReprogramacion);
  await esperar(async () => (await texto("#diasCoberturaContinua")).trim() === "30 días", "cobertura reprogramada");
  await esperar(async () => (await texto("#cupoDisponible")).trim() === "9", "cupo tras la reprogramación");
  assert.equal(reprogramaciones().length, 1);
  assert.equal(reprogramaciones()[0].status, 204);
  assert.equal(altasDe(destino).length, 0);
  assert.equal(await visible(reprogramar), false);
  completado = true;
} catch (error) {
  console.error(error);
  console.error("Operaciones:", operaciones.map(op => [op.ruta, op.status, op.status >= 400 ? op.body : ""]));
  console.error("Últimas lecturas:", lecturas.slice(-16));
  console.error("Confirmaciones:", confirmaciones);
  if (diagnostico) console.error("Pantalla:", await diagnostico().catch(() => null));
} finally {
  clearTimeout(watchdog);
  ws?.close();
  server.closeAllConnections();
  server.close();
  browser.kill();
  await cola;
  await rm(perfil, { recursive: true, force: true, maxRetries: 4 }).catch(() => {});
  if (completado) process.stdout.write('{"done":true}\n');
  process.exitCode = completado ? 0 : 1;
  process.stdin.destroy();
}
