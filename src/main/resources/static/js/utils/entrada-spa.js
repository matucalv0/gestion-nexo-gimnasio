const pagina = location.pathname.split("/").pop();
const ruta = {
  "registrar-pago.html": "registrar-pago",
  "socio-detalle.html": "socio-detalle",
  "asistencias.html": "asistencias",
}[pagina];
if (ruta) location.replace(new URL(`index.html#/${ruta}${location.search}`, location.href).href);
