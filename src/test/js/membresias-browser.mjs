import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { existsSync } from "node:fs";
import { mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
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
const perderRespuesta = new Set([B, "93000004"]);
let intercalar = true;
let perderCorreccion = true;
let perderVentaProductos = true;
let retenerVista = false;
let capacidadDeshabilitada = false;
let liberarVista;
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
    if (ruta === "/pagos/capacidades" && capacidadDeshabilitada && respuesta.status === 200) {
      respuesta.body = JSON.stringify({ coberturaRetroactivaCobroActual: false });
    }
    if (req.method !== "GET") operaciones.push({ ruta, comando, ...respuesta });
    else lecturas.push([ruta, respuesta.status, ruta.endsWith("/asistencias-disponibles") ? respuesta.body : ""]);
    if (ruta.endsWith("/correccion-cobertura") && respuesta.status === 204 && perderCorreccion) {
      perderCorreccion = false;
      res.writeHead(502).end();
      return;
    }
    if (alta && comando.dniSocio == null && respuesta.status === 201 && perderVentaProductos) {
      perderVentaProductos = false;
      res.writeHead(502).end();
      return;
    }
    if (retenerVista && ruta === "/pagos/vista-previa-cobertura" && comando.dniSocio === C && comando.modalidadInicio === "HOY") {
      retenerVista = false;
      await new Promise(resolve => { liberarVista = resolve; });
    }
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
      void cdp("Page.handleJavaScriptDialog", { accept: false });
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
  const capturar = async (nombre, selector) => {
    if (!process.env.NEXO_UX_CAPTURAS) return;
    const carpeta = resolve(process.env.NEXO_UX_CAPTURAS);
    await mkdir(carpeta, { recursive: true });
    await evaluar("document.querySelectorAll('#notification-container button').forEach(boton => boton.click())");
    if (selector) {
      await evaluar(`document.querySelector(${JSON.stringify(selector)}).scrollIntoView({ block: "center", behavior: "instant" })`);
    } else await evaluar("window.scrollTo({ top: 0, behavior: 'instant' })");
    const imagen = await cdp("Page.captureScreenshot", { format: "png" });
    await writeFile(join(carpeta, `${nombre}.png`), Buffer.from(imagen.data, "base64"));
  };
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
  const pantallaPago = async (dni, extra = "", plan = "9301") => {
    await navegar(`registrar-pago?dni=${dni}${extra}`);
    await esperar(() => evaluar(`document.querySelector('#buscarSocio')?.value.includes('${dni}')`), `socio ${dni} precargado`);
    await elegir("#tipoDetalle", "MEMBRESIA");
    await elegir("#membresia", plan);
    await esperar(() => visible("#modalidadPago"), "modalidades de pago visibles");
    assert.deepEqual(await evaluar("(() => { const c = document.querySelector('#cantidad'); return [c.disabled, c.value] })()"), [true, "1"]);
  };

  await cdp("Page.enable");
  await cdp("Runtime.enable");
  await cdp("Page.addScriptToEvaluateOnNewDocument", { source: `
    localStorage.setItem('user', '{"username":"review-n14","rol":"[{authority=ROLE_ADMIN}]"}');
    localStorage.setItem('sessionStart', String(Date.now()));
  ` });
  await cdp("Emulation.setDeviceMetricsOverride", { width: 1280, height: 850, deviceScaleFactor: 1, mobile: false });
  const confirmarPago = '[data-accion="confirmar-pago"]';
  const enviarPago = 'button[type="submit"][form="pagoForm"]';
  await cdp("Emulation.setTimezoneOverride", { timezoneId: "Asia/Tokyo" });
  const fechaLocal = fecha => fecha.split("-").reverse().join("/");
  const ayer = new Date(`${fixture.hoy}T12:00Z`);
  ayer.setUTCDate(ayer.getUTCDate() - 1);
  const fechaAyer = ayer.toISOString().slice(0, 10);
  capacidadDeshabilitada = true;
  await pantallaPago("93000006");
  await elegir("#modalidadPago", "PERSONALIZADA");
  assert.equal(await evaluar("document.querySelector('#fechaCustom').min"), fixture.hoy);
  await elegir("#fechaCustom", fechaAyer);
  assert.equal(await evaluar("document.querySelector('#fechaCustom').validity.rangeUnderflow"), true);
  await esperar(async () => !(await texto("#impactoPago")).includes("Nueva cobertura"), "no cotizar nueva cobertura anterior deshabilitada");
  capacidadDeshabilitada = false;
  await cdp("Page.navigate", { url: `${origen}/asistencias.html` });
  const registro = "#tablaAsistenciasBody";
  await esperar(async () => /00:01[\s\S]*Válida/.test(await texto(registro)), "cruce de medianoche argentino, válida");
  assert.match(await texto(registro), /23:59[\s\S]*Pendiente/);
  await esperar(async () => /00:00 - 01:00/.test(await texto("#kpiHoraPico")), "hora pico calculada en Argentina");
  await elegir("#inputBusqueda", "93000006");
  await elegir("#filtroDesde", fechaAyer);
  await elegir("#filtroHasta", fechaAyer);
  await click("#btnBuscar");
  await esperar(async () => !(await texto(registro)).includes("00:01"), "filtro comercial argentino");
  assert.match(await texto(registro), new RegExp(`${fechaLocal(fechaAyer)}\\s*23:59\\s*Pendiente`));
  await capturar("despues-asistencias-desktop", "#tablaAsistenciasBody");
  await navegar("socio-detalle?dni=93000006");
  await esperar(async () => /no tiene cobertura vigente/.test(await texto("#membresiaContainer")), "ficha sin membresías");
  await pantallaPago("93000006");
  assert.equal(await evaluar("document.querySelector('#modalidadPago').value"), "HOY");
  await esperar(async () => /Nueva cobertura/.test(await texto("#impactoPago")), "alta sin cobertura previa");
  assert.doesNotMatch(await texto("#impactoPago"), /Se pierden/);
  await capturar("despues-pago-desktop", "#impactoPago");
  await click(enviarPago);
  await esperar(() => visible(confirmarPago), "confirmación de alta sin cobertura");
  await capturar("despues-confirmacion-desktop");
  await click('[data-accion="cancelar-pago"]');
  await elegir("#modalidadPago", "PERSONALIZADA");
  await elegir("#fechaCustom", fechaAyer);
  await esperar(async () => /asistencia válida que debe conservarse/.test(await texto("#impactoPago")), "conflicto de asistencia válida informado antes del pago");
  await navegar("home");
  await esperar(async () => /Período vigente: 1 día/.test(await texto("#listaPorVencer")), "tablero: día final inclusivo");
  await click("#kpiPorVencerCard");
  assert.match(await texto("#listaPorVencer"), /Fin de cobertura continua[\s\S]*Hoy/);
  await navegar("socios");
  const tablaSocios = "#tablaSociosMasterBody";
  await esperar(async () => /93000002/.test(await texto(tablaSocios)), "socio futuro incluido en Todos (H4)");
  assert.equal(await texto("#contadorTodos"), "6");
  assert.equal(await texto("#contadorFuturos"), "2");
  await click('#segmentedControl button[data-value="FUTUROS"]');
  await esperar(async () => /93000002/.test(await texto(tablaSocios)) &&
    !/93000004/.test(await texto(tablaSocios)), "filtro Programados (H4)");
  assert.match(await texto(tablaSocios), /Programada/);
  assert.equal(await texto("#contadorTodos"), "6");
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
  await esperar(() => evaluar("document.querySelectorAll('[data-contrato]').length === 1"), "vista vigente por defecto");
  await esperar(async () => !/Cargando/.test(await texto("#kpiVisitas")), "resumen completo");
  await capturar("despues-ficha-desktop");
  await click('[data-filtro="futuras"]');
  assert.match(await texto("#membresiaContainer"), /cuando no hay cobertura vigente/);
  await click('[data-filtro="historicas"]');
  assert.equal(await evaluar("document.querySelectorAll('[data-contrato]').length"), 6);
  await click("#btnMasMembresias");
  assert.equal(await evaluar("document.querySelectorAll('[data-contrato]').length"), 10);
  await capturar("despues-historial-desktop", "#membresiaContainer");

  await cdp("Emulation.setDeviceMetricsOverride", { width: 390, height: 840, deviceScaleFactor: 1, mobile: true });
  await cdp("Emulation.setTouchEmulationEnabled", { enabled: true, maxTouchPoints: 1 });
  movil = true;
  await pantallaPago(B);
  assert.equal(await evaluar("document.querySelector('#modalidadPago').value"), "CONTINUAR");
  await elegir("#tipoDetalle", "PRODUCTO");
  await elegir("#producto", "9301");
  await click("#btnAgregarDetalle");
  await elegir("#tipoDetalle", "MEMBRESIA");
  await elegir("#membresia", "9301");
  await esperar(async () => /Nueva cobertura/.test(await texto("#impactoPago")), "vista previa de pago mixto");
  const vistasMixtas = () => operaciones.filter(op => op.ruta.includes("vista-previa") && op.comando.dniSocio === B).length;
  const vistasAntes = vistasMixtas();
  await click(enviarPago);
  assert.match(await texto(".confirmacion-contenido"), /210,00/);
  await click(confirmarPago);
  await esperar(async () => /resultado del pago es incierto/i.test(await texto("#notification-container")), "primera respuesta perdida tras commit");
  assert.equal(altasDe(B).length, 1);
  const [intencion] = await pendientes("pago");
  assert.equal(JSON.parse(intencion.command).confirmacionImpacto, altasDe(B)[0].comando.confirmacionImpacto);
  await cdp("Page.reload");
  await click('.confirmacion-nexo[open] button[value="confirmar"]');
  await esperar(() => altasDe(B).length === 2, "replay del comando pendiente después de recargar");
  assert.deepEqual(altasDe(B)[1].comando, altasDe(B)[0].comando);
  assert.equal(vistasMixtas(), vistasAntes);
  await esperar(async () => (await pendientes("pago")).length === 0, "intención recuperada");
  await navegar(`socio-detalle?dni=${B}`);
  await esperar(async () => (await texto("#cupoDisponible")).trim() === "8", "asistencia reevaluada y cupo");
  assert.equal((await texto("#expiryDays")).trim(), "30 días");
  assert.equal((await texto("#diasCoberturaContinua")).trim(), "38 días");
  await esperar(async () => /Próxima:/.test(await texto("#proximaCobertura")), "próxima membresía (B)");
  assert.match(await texto("#membresiaContainer"), /Cupo: 2 por semana/);
  assert.match(await texto("#cupoUtilizado"), /1 asistencia utilizada/);
  await esperar(async () => !/Cargando/.test(await texto("#kpiVisitas")), "resumen móvil completo");
  await capturar("despues-ficha-movil");
  await capturar("despues-membresias-movil", "#membresiaContainer");
  await click("#btnRenovarMembresia");
  assert.equal(await evaluar("document.querySelector('#modalidadRenovacion').value"), "CONTINUAR");
  await esperar(async () => /Nueva cobertura/.test(await texto("#impactoRenovacion")), "renovación en ficha con vista previa");
  await click("#btnRevisarRenovacion");
  await click(confirmarPago);
  await esperar(async () => (await texto("#diasCoberturaContinua")).trim() === "68 días", "renovación normal en ficha");

  await pantallaPago(C);
  assert.equal(await evaluar("document.querySelector('#modalidadPago').value"), "CONTINUAR");
  retenerVista = true;
  await elegir("#modalidadPago", "HOY");
  await esperar(() => liberarVista, "respuesta anterior retenida");
  await elegir("#modalidadPago", "CONTINUAR");
  await esperar(async () => /Nueva cobertura/.test(await texto("#impactoPago")), "respuesta de la modalidad nueva");
  const nuevaVista = await texto("#impactoPago");
  assert.doesNotMatch(nuevaVista, /Se pierden/);
  const contarRespuestas = () => evaluar("performance.getEntriesByType('resource').filter(e => e.name.endsWith('/pagos/vista-previa-cobertura')).length");
  const previasRespondidas = await contarRespuestas();
  liberarVista();
  await esperar(async () => (await contarRespuestas()) > previasRespondidas, "respuesta anterior entregada");
  assert.equal(await texto("#impactoPago"), nuevaVista);
  await elegir("#modalidadPago", "HOY");
  await esperar(async () => /Se pierden 30/.test(await texto("#impactoPago")), "pérdida antes de enviar");
  await capturar("despues-pago-movil", "#impactoPago");
  await click(enviarPago);
  await capturar("despues-confirmacion-movil");
  await click('[data-accion="cancelar-pago"]');
  assert.equal(altasDe(C).length, 0);
  assert.equal(await evaluar("document.querySelector('#membresia').value"), "9301");
  await elegir("#modalidadPago", "PERSONALIZADA");
  assert.equal(await visible("#fechaCustom"), true);
  await elegir("#fechaCustom", fixture.fechaC);
  await esperar(async () => /Se pierden 25/.test(await texto("#impactoPago")), "vista previa de fecha personalizada");
  await click(enviarPago);
  await click(confirmarPago);
  await esperar(async () => /El impacto del pago cambió/.test(await texto("#impactoPago")), "nuevo impacto tras confirmación obsoleta");
  assert.match(await texto("#impactoPago"), /Se pierden 25/);
  assert.equal((await texto("#impactoPago")).split("→").length - 1, 3);
  assert.equal(altasDe(C).length, 1);
  assert.equal(altasDe(C)[0].status, 409);
  assert.equal((await pendientes("pago")).length, 0);
  await click(enviarPago);
  await click(confirmarPago);
  await esperar(() => altasDe(C).length === 2, "nueva confirmación explícita (C)");
  const [obsoleta, confirmada] = altasDe(C);
  assert.notEqual(confirmada.comando.confirmacionImpacto, obsoleta.comando.confirmacionImpacto);
  assert.notEqual(confirmada.comando.idempotencyKey, obsoleta.comando.idempotencyKey);
  assert.equal(confirmada.status, 201);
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
  await pantallaPago(dni);
  await click(enviarPago);
  await click(confirmarPago);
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
  await click(confirmarPago);
  await esperar(async () => altasDe(dni).length === 2 && (await pendientes("pago")).length === 1, "compra nueva confirmada (H2)");
  assert.equal(contarVistas(), 2);
  assert.equal(altasDe(dni)[1].status, 201);
  assert.notEqual(altasDe(dni)[1].comando.idempotencyKey, original.key);
  assert.notEqual(altasDe(dni)[1].comando.confirmacionImpacto, JSON.parse(original.command).confirmacionImpacto);
  assert.deepEqual(await pendientes("pago"), [original]);

  await navegar(`registrar-pago?dni=${dni}&replay=1`);
  await click('.confirmacion-nexo[open] button[value="cancelar"]');
  await esperar(() => evaluar(`document.querySelector('#buscarSocio')?.value.includes('${dni}')`), "formulario recuperado");
  await elegir("#tipoDetalle", "MEMBRESIA");
  await elegir("#membresia", "9301");
  await click(enviarPago);
  await click('dialog[open] button[value="reintentar"]');
  await esperar(async () => altasDe(dni).length === 3 && (await pendientes("pago")).length === 0, "operación original resuelta (H2)");
  assert.deepEqual(altasDe(dni)[2].comando, altasDe(dni)[0].comando);
  assert.equal(contarVistas(), 3);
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
  await evaluar(`localStorage.setItem('user', '{"username":"review-n14","rol":"EMPLEADO"}')`);
  await esperar(async () => /Solo un administrador/.test(await texto("#membresiaContainer")), "D7 explica la restricción a empleado");
  assert.equal(await visible(reprogramar), false);
  await evaluar(`localStorage.setItem('user', '{"username":"review-n14","rol":"ADMIN"}')`);
  await click('[data-filtro="futuras"]');
  await esperar(() => visible(reprogramar), "adelanto visible y previamente validado");
  await capturar("despues-futuras-desktop", "#membresiaContainer");
  await click(reprogramar);
  await esperar(() => visible(confirmarReprogramacion), "diálogo de adelanto");
  assert.match(await texto(".confirmacion-contenido"),
    /Cobro adicional:.*0,00[\s\S]*Conserva 30 días[\s\S]*2 por semana[\s\S]*Membresía posterior/);
  await capturar("despues-adelanto-desktop");
  assert.equal(reprogramaciones().length, 0);
  await click('[data-accion="cancelar-reprogramacion"]');
  assert.equal(await visible(confirmarReprogramacion), false);
  await click(reprogramar);
  await click(confirmarReprogramacion);
  await esperar(async () => (await texto("#diasCoberturaContinua")).trim() === "60 días", "cobertura reprogramada");
  await esperar(async () => (await texto("#cupoDisponible")).trim() === "9", "cupo tras la reprogramación");
  assert.equal(reprogramaciones().length, 1);
  assert.equal(reprogramaciones()[0].status, 204);
  assert.equal(altasDe(destino).length, 0);
  assert.equal(await visible(reprogramar), false);
  if (fixture.retro) {
    assert.equal((await solicitar({ sembrarRetro: true })).status, 200);
    const cargarCobroTardio = async (socio, coberturaRetroactiva) => {
      await pantallaPago(socio, "", "9701");
      await click("#cobroAnterior");
      await elegir("#fechaCobro", fechaAyer);
      await elegir("#importeAcreditado", "12000");
      await elegir("#motivoRegistroTardio", "Recibo sintético validado");
      await elegir("#referenciaCobro", "REF-DEMO");
      if (coberturaRetroactiva) {
        await elegir("#modalidadPago", "PERSONALIZADA");
        await elegir("#fechaCustom", fechaAyer);
      }
      await esperar(async () => /Nueva cobertura · Funcional demo/.test(await texto("#impactoPago")), "vista de cobro tardío");
      await click(enviarPago);
      await esperar(() => visible(confirmarPago), "confirmación de cobro tardío");
      assert.match(await texto(".confirmacion-contenido"), new RegExp(`Fecha efectiva del cobro: ${fechaLocal(fechaAyer)}`));
      assert.match(await texto(".confirmacion-contenido"), /Importe:.*12\.000,00[\s\S]*referencia:.*18\.000,00/);
    };
    await cargarCobroTardio("97000001", false);
    assert.match(await texto(".confirmacion-contenido"), new RegExp(`Funcional demo: ${fechaLocal(fixture.hoy)}`));
    await capturar("h3-cobro-tardio-desktop");
    await click(confirmarPago);
    await esperar(() => altasDe("97000001").length === 1, "registro tardío confirmado");
    assert.equal(altasDe("97000001")[0].status, 201);
    assert.equal(JSON.parse(altasDe("97000001")[0].body).fecha, fechaAyer);

    await cdp("Emulation.setDeviceMetricsOverride", { width: 390, height: 840, deviceScaleFactor: 1, mobile: true });
    await cdp("Emulation.setTouchEmulationEnabled", { enabled: true, maxTouchPoints: 1 });
    movil = true;
    await cargarCobroTardio("97000002", true);
    assert.match(await texto(".confirmacion-contenido"), /Asistencias pendientes que se podrán validar: 1/);
    await capturar("h3-cobro-y-cobertura-movil");
    await click(confirmarPago);
    await esperar(() => altasDe("97000002").length === 1, "alta combinada confirmada");
    assert.equal(altasDe("97000002")[0].status, 201);

    await navegar("socio-detalle?dni=97000003");
    const correccion = '[data-contrato="9703"] .ficha-correccion';
    await click(`${correccion} summary`);
    await elegir(`${correccion} [name=inicio]`, fechaAyer);
    await elegir(`${correccion} [name=motivo]`, "Fecha pactada en recibo demo");
    const correcciones = () => operaciones.filter(op => op.ruta.endsWith("/correccion-cobertura"));
    await click(`${correccion} button[type=submit]`);
    await esperar(() => visible('[data-accion="confirmar-correccion"]'), "revisión de corrección");
    assert.match(await texto(".confirmacion-contenido"), /Pago #9703[\s\S]*Conserva 30 días[\s\S]*Cobro adicional:.*0,00/);
    await capturar("h3-correccion-movil");
    await click('[data-accion="cancelar-correccion"]');
    assert.equal(correcciones().length, 0);
    await click(`${correccion} button[type=submit]`);
    await click('[data-accion="confirmar-correccion"]');
    await esperar(() => correcciones().length === 1, "corrección guardada");
    assert.equal(correcciones()[0].status, 204);
    await esperar(() => visible('[data-accion="reintentar-correccion"]'), "resultado incierto comprobable");
    const vistasCorreccion = () => operaciones.filter(op => op.ruta.endsWith("/correccion-cobertura/vista-previa")).length;
    assert.match(await texto(`${correccion} button[type=submit]`), /corrección nueva/);
    const otroInicio = new Date(`${fechaAyer}T12:00:00Z`);
    otroInicio.setUTCDate(otroInicio.getUTCDate() - 1);
    await elegir(`${correccion} [name=inicio]`, otroInicio.toISOString().slice(0, 10));
    await click(`${correccion} button[type=submit]`);
    await esperar(() => visible('[data-accion="confirmar-correccion"]'), "nueva intención revisada expresamente");
    await click('[data-accion="cancelar-correccion"]');
    assert.equal(correcciones().length, 1);
    const previas = vistasCorreccion();
    await cdp("Page.reload");
    await click('[data-accion="reintentar-correccion"]');
    await esperar(async () => correcciones().length === 2 && !await visible('[data-accion="reintentar-correccion"]'),
      "replay de la corrección tras recargar");
    assert.equal(vistasCorreccion(), previas);
    assert.deepEqual(correcciones()[1].comando, correcciones()[0].comando);
    assert.equal(correcciones()[1].status, 204);
    assert.equal(altasDe("97000003").length, 0);

    await cdp("Emulation.setDeviceMetricsOverride", { width: 1280, height: 850, deviceScaleFactor: 1, mobile: false });
    await cdp("Emulation.setTouchEmulationEnabled", { enabled: false });
    movil = false;
    await navegar("registrar-pago");
    await esperar(() => evaluar(`Boolean(document.querySelector('#producto option[value="9701"]')
      && document.querySelector('#empleado')?.value && document.querySelector('#medioPago')?.value
      && document.querySelector('#cantidad')?.disabled)`), "formulario de pago inicializado");
    await elegir("#tipoDetalle", "PRODUCTO");
    await elegir("#producto", "9701");
    assert.equal(await evaluar("document.querySelector('#precio').value"), "1000");
    await click("#btnAgregarDetalle");
    await esperar(async () => /Botella demo/.test(await texto("#detallesBody")), "producto agregado al carrito");
    const ventas = () => operaciones.filter(op => op.ruta === "/pagos" && op.comando?.dniSocio == null);
    await click(enviarPago);
    await esperar(() => visible(confirmarPago), "cotización vinculante de productos");
    assert.match(await texto(".confirmacion-contenido"), /Importe:.*1\.000,00/);
    assert.equal((await solicitar({ precioProductosF5: 1100 })).status, 200);
    await click(confirmarPago);
    await esperar(async () => /Cotización de productos:.*1\.100,00/.test(await texto("#impactoPago")), "cotización cambiada");
    assert.match(await texto("#lblTotal"), /1\.100,00/);
    assert.match(await texto("#lblSubtotal"), /1\.100,00/);
    assert.match(await texto("#detallesBody"), /1\.100,00/);
    assert.equal(ventas()[0].status, 409);
    assert.match(await texto("#detallesBody"), /Botella demo/);
    await click(enviarPago);
    await esperar(() => visible(confirmarPago), "nueva aceptación");
    assert.match(await texto(".confirmacion-contenido"), /Importe:.*1\.100,00/);
    await capturar("f5-cotizacion-productos");
    await click(confirmarPago);
    await esperar(async () => ventas().length === 2 && (await pendientes("pago")).length === 1, "venta aplicada con respuesta perdida");
    assert.equal(ventas()[1].status, 201);
    assert.equal((await solicitar({ precioProductosF5: 1200 })).status, 200);
    await cdp("Page.reload");
    await click('.confirmacion-nexo[open] button[value="confirmar"]');
    await esperar(async () => ventas().length === 3 && (await pendientes("pago")).length === 0, "replay conserva la venta");
    assert.deepEqual(ventas()[2].comando, ventas()[1].comando);
    assert.equal(JSON.parse(ventas()[2].body).monto, 1100);
  }
  assert.deepEqual(confirmaciones, []);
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
