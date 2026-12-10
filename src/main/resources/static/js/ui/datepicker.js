// El input nativo conserva su valor ISO, validación y eventos de formulario.
const meses = ["Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio",
  "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre"];
const dias = ["Lu", "Ma", "Mi", "Ju", "Vi", "Sá", "Do"];
const pad = n => String(n).padStart(2, "0");
const iso = (y, m, d) => `${String(y).padStart(4, "0")}-${pad(m + 1)}-${pad(d)}`;
let abierto;
let iniciado = false;

function cerrar(devolverFoco = false) {
  if (!abierto) return;
  const { panel, boton } = abierto;
  panel.remove();
  boton.setAttribute("aria-expanded", "false");
  abierto = null;
  if (devolverFoco && boton.isConnected) boton.focus();
}

function montar(input) {
  if (input.dataset.nexoDatepicker) return;
  input.dataset.nexoDatepicker = "true";
  const wrapper = document.createElement("span");
  wrapper.className = "nexo-fecha";
  input.before(wrapper);
  wrapper.append(input);
  const boton = document.createElement("button");
  boton.type = "button";
  boton.className = "nexo-fecha-boton";
  boton.setAttribute("aria-label", `Abrir calendario: ${input.getAttribute("aria-label") || input.labels?.[0]?.textContent?.trim() || "fecha"}`);
  boton.setAttribute("aria-haspopup", "dialog");
  boton.setAttribute("aria-expanded", "false");
  boton.innerHTML = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true"><rect x="3" y="5" width="18" height="16" rx="2"/><path d="M7 3v4M17 3v4M3 10h18M7 14h2M11 14h2M15 14h2M7 18h2M11 18h2"/></svg>';
  wrapper.append(boton);
  const sincronizar = () => {
    wrapper.hidden = input.hidden;
    boton.disabled = input.disabled || input.readOnly;
    if ((input.hidden || boton.disabled) && abierto?.input === input) cerrar();
  };
  new MutationObserver(sincronizar).observe(input, { attributes: true, attributeFilter: ["hidden", "disabled", "readonly"] });
  sincronizar();
  boton.addEventListener("click", () => abrir(input, boton));
  input.addEventListener("click", event => {
    if (!input.disabled && !input.readOnly) {
      event.preventDefault();
      abrir(input, boton);
    }
  });
}

function abrir(input, boton) {
  if (abierto?.input === input) { cerrar(); return; }
  cerrar();
  const hoy = new Date();
  const partes = /^(\d{4})-(\d{2})-(\d{2})$/.exec(input.value);
  let year = partes ? Number(partes[1]) : hoy.getFullYear();
  let month = partes ? Number(partes[2]) - 1 : hoy.getMonth();
  const panel = document.createElement("div");
  panel.className = "nexo-calendario";
  panel.setAttribute("role", "dialog");
  panel.setAttribute("aria-label", "Seleccionar fecha");
  (input.closest("dialog[open]") || document.body).append(panel);
  abierto = { input, boton, panel };
  boton.setAttribute("aria-expanded", "true");

  function colocar() {
    const r = boton.getBoundingClientRect();
    const ancho = Math.min(320, window.innerWidth - 16);
    panel.style.width = `${ancho}px`;
    panel.style.left = `${Math.max(8, Math.min(r.right - ancho, window.innerWidth - ancho - 8))}px`;
    const altura = panel.offsetHeight;
    const preferida = r.bottom + altura + 8 > window.innerHeight ? r.top - altura - 6 : r.bottom + 6;
    panel.style.top = `${Math.max(8, Math.min(preferida, window.innerHeight - altura - 8))}px`;
  }

  function dibujar() {
    panel.replaceChildren();
    const cabecera = document.createElement("div");
    cabecera.className = "nexo-calendario-cabecera";
    const anterior = document.createElement("button");
    anterior.type = "button"; anterior.textContent = "‹"; anterior.setAttribute("aria-label", "Mes anterior");
    anterior.addEventListener("click", () => { if (--month < 0) { month = 11; year--; } dibujar(); });
    const selectorMes = document.createElement("select");
    selectorMes.setAttribute("aria-label", "Mes");
    meses.forEach((nombre, i) => selectorMes.add(new Option(nombre, String(i), false, i === month)));
    selectorMes.addEventListener("change", () => { month = Number(selectorMes.value); dibujar(); });
    const selectorAnio = document.createElement("input");
    selectorAnio.type = "number"; selectorAnio.min = "1"; selectorAnio.max = "9999";
    selectorAnio.value = String(year); selectorAnio.setAttribute("aria-label", "Año");
    selectorAnio.addEventListener("change", () => {
      const n = Number(selectorAnio.value);
      if (Number.isInteger(n) && n >= 1 && n <= 9999) year = n;
      dibujar();
    });
    const siguiente = document.createElement("button");
    siguiente.type = "button"; siguiente.textContent = "›"; siguiente.setAttribute("aria-label", "Mes siguiente");
    siguiente.addEventListener("click", () => { if (++month > 11) { month = 0; year++; } dibujar(); });
    anterior.disabled = year <= 1 && month === 0;
    siguiente.disabled = year >= 9999 && month === 11;
    cabecera.append(anterior, selectorMes, selectorAnio, siguiente);
    panel.append(cabecera);
    const grilla = document.createElement("div");
    grilla.className = "nexo-calendario-grilla";
    dias.forEach(dia => { const celda = document.createElement("span"); celda.className = "nexo-calendario-dia-semana"; celda.textContent = dia; grilla.append(celda); });
    const primero = new Date(0); primero.setUTCFullYear(year, month, 1); primero.setUTCHours(12, 0, 0, 0);
    const huecos = (primero.getUTCDay() + 6) % 7;
    for (let i = 0; i < huecos; i++) grilla.append(document.createElement("span"));
    const ultimo = new Date(0); ultimo.setUTCFullYear(year, month + 1, 0);
    for (let dia = 1; dia <= ultimo.getUTCDate(); dia++) {
      const valor = iso(year, month, dia);
      const opcion = document.createElement("button");
      opcion.type = "button"; opcion.textContent = String(dia);
      opcion.setAttribute("aria-label", `${dia} de ${meses[month]} de ${year}`);
      if (valor === input.value) { opcion.classList.add("seleccionado"); opcion.setAttribute("aria-current", "date"); }
      if (valor === iso(hoy.getFullYear(), hoy.getMonth(), hoy.getDate())) opcion.classList.add("hoy");
      opcion.disabled = Boolean((input.min && valor < input.min) || (input.max && valor > input.max));
      opcion.addEventListener("click", () => {
        input.value = valor;
        input.dispatchEvent(new Event("input", { bubbles: true }));
        input.dispatchEvent(new Event("change", { bubbles: true }));
        cerrar(true);
      });
      grilla.append(opcion);
    }
    panel.append(grilla);
    const acciones = document.createElement("div");
    acciones.className = "nexo-calendario-acciones";
    if (!input.required) {
      const limpiar = document.createElement("button");
      limpiar.type = "button"; limpiar.textContent = "Limpiar";
      limpiar.addEventListener("click", () => {
        input.value = "";
        input.dispatchEvent(new Event("input", { bubbles: true }));
        input.dispatchEvent(new Event("change", { bubbles: true }));
        cerrar(true);
      });
      acciones.append(limpiar);
    }
    const cerrarBoton = document.createElement("button");
    cerrarBoton.type = "button"; cerrarBoton.textContent = "Cerrar";
    cerrarBoton.addEventListener("click", () => cerrar(true));
    acciones.append(cerrarBoton);
    panel.append(acciones);
    colocar();
  }
  dibujar();
  panel.querySelector(".nexo-calendario-grilla .seleccionado:not(:disabled), .nexo-calendario-cabecera select")?.focus();
}

export function iniciarDatepickers() {
  if (iniciado) return;
  iniciado = true;
  const link = document.createElement("link");
  link.rel = "stylesheet";
  link.href = new URL("../../css/datepicker.css", import.meta.url).href;
  document.head.append(link);
  const buscar = raiz => {
    if (raiz.nodeType !== Node.ELEMENT_NODE) return;
    if (raiz.matches?.('input[type="date"]')) montar(raiz);
    raiz.querySelectorAll?.('input[type="date"]').forEach(montar);
  };
  buscar(document.body);
  new MutationObserver(registros => {
    for (const registro of registros) for (const nodo of registro.addedNodes) buscar(nodo);
    if (abierto && !abierto.input.isConnected) cerrar();
  }).observe(document.body, { childList: true, subtree: true });
  document.addEventListener("pointerdown", event => {
    if (abierto && !abierto.panel.contains(event.target) && event.target !== abierto.boton
        && !abierto.boton.contains(event.target) && event.target !== abierto.input) cerrar();
  });
  document.addEventListener("keydown", event => { if (event.key === "Escape" && abierto) { event.preventDefault(); cerrar(true); } });
  window.addEventListener("resize", () => cerrar());
  window.addEventListener("scroll", event => { if (abierto && !abierto.panel.contains(event.target)) cerrar(); }, true);
}
