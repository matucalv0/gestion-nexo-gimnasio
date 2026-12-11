import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { fechaComercialISO } from "../../main/resources/static/js/utils/date-utils.js";

// El navegador puede estar en cualquier zona horaria: el día comercial siempre
// debe ser el argentino, no el de la máquina del usuario.
const casos = [
  ["2026-03-31T23:59:59Z", "2026-03-31", "20:59:59 ART"],
  ["2026-04-01T00:00:00Z", "2026-03-31", "21:00:00 ART (UTC ya cambió de día)"],
  ["2026-04-01T02:59:59Z", "2026-03-31", "23:59:59 ART"],
  ["2026-04-01T03:00:00Z", "2026-04-01", "00:00:00 ART del día siguiente"],
  ["2026-05-01T02:59:59Z", "2026-04-30", "23:59:59 ART, cambio de mes"],
  ["2026-05-01T03:00:00Z", "2026-05-01", "00:00:00 ART, cambio de mes"],
  ["2027-01-01T02:59:59Z", "2026-12-31", "23:59:59 ART, cambio de año"],
  ["2027-01-01T03:00:00Z", "2027-01-01", "00:00:00 ART, cambio de año"],
];

for (const [instante, esperado, descripcion] of casos) {
  assert.equal(fechaComercialISO(new Date(instante)), esperado,
    `${descripcion}: ${instante} debe ser ${esperado}`);
}

// Ninguna pantalla debe calcular "hoy" con la zona del navegador.
const paginas = ["home", "finanzas", "pagos", "asistencias", "socios"];
for (const pagina of paginas) {
  const fuente = readFileSync(`src/main/resources/static/js/pages/${pagina}.js`, "utf8");
  assert.ok(!fuente.includes("toISOString().split(\"T\")[0]") || fuente.includes("T12:00:00Z"),
    `${pagina}.js no debe derivar la fecha comercial de toISOString()`);
  if (fuente.includes("fechaComercialISO")) {
    assert.ok(fuente.includes("date-utils.js"),
      `${pagina}.js debe importar fechaComercialISO desde date-utils.js`);
  }
}

// HEADER del home: día y mes en español, siempre en hora argentina.
const home = readFileSync("src/main/resources/static/js/pages/home.js", "utf8");
assert.ok(home.includes("America/Argentina/Buenos_Aires"),
  "El encabezado del home debe fijar la zona comercial explícitamente");

console.log("zona-horaria-navegador: OK en TZ=" + (process.env.TZ ?? "local"));
