import { checkAuth, logout, getCurrentUser } from "../auth/auth.js";
import { authFetch } from "../api/api.js";
import { Alerta } from "../ui/alerta.js";
import { renderTabla } from "../ui/tabla.js";
import { navigateTo, getRouteParams } from "../utils/navigate.js";
import { fechaComercialISO, formatDate } from "../utils/date-utils.js";
import { ajustarFechaPersonalizada, crearVistaPreviaCobertura, formatImporte, modalidadPredeterminada, permiteCoberturaAnterior, recuperarPagosPendientes, registrarPagoConCobertura } from "../utils/pago-cobertura.js";

checkAuth();

/* ================== STATE ================== */
let detalles = [];
let productosCache = [];
let membresiasCache = [];
let descuentosCache = [];
let socioSeleccionado = null;
let isSubmitting = false;
let montada = false;
let vistaPrevia;
let coberturaAnteriorHabilitada = false;

/* ================== INIT ================== */
export async function init() {
  montada = true;
  const panel = document.getElementById("impactoPago");
  const total = document.getElementById("lblTotal");
  vistaPrevia = crearVistaPreviaCobertura(panel, authFetch, impacto => {
    if (!total?.isConnected || impacto.inicio) return;
    total.textContent = formatImporte(impacto.monto);
    document.getElementById("lblSubtotal").textContent = total.textContent;
    const filas = detallesBody.querySelectorAll("tr");
    impacto.preciosCotizados?.forEach((importe, i) => {
      if (filas[i]?.cells[3]) filas[i].cells[3].textContent = formatImporte(importe);
    });
  });
  await recuperarPagosPendientes("pago", authFetch, Alerta, panel);
  if (!montada) return;
  coberturaAnteriorHabilitada = await permiteCoberturaAnterior(authFetch);
  if (!montada) return;
  // Cargar datos en paralelo para mayor velocidad
  await Promise.all([
    cargarMediosPago(),
    cargarMembresias(),
    cargarProductos(),
    cargarEmpleados(),
    cargarDescuentos(),
  ]);
  if (!montada) return;
  const btnLogout = document.getElementById("btnLogout");

  const params = getRouteParams();
  const dniFromFicha = params.get("dni");

  tipoDetalle.addEventListener("change", onTipoDetalleChange);
  producto.addEventListener("change", () => { cargarPrecioProducto(); calcularTotalesConPreview(); });
  membresia.addEventListener("change", () => { cargarPrecioMembresia(); calcularTotalesConPreview(); });
  cantidad.addEventListener("input", calcularTotalesConPreview);
  btnAgregarDetalle.addEventListener("click", agregarDetalle);
  document.getElementById("btnAgregarDetalleM")?.addEventListener("click", agregarDetalle);

  const descuentoSelect = document.getElementById("descuento");
  if (descuentoSelect) {
    descuentoSelect.addEventListener(
      "change",
      actualizarPrecioMembresiaPorDescuento,
    );
  }
  pagoForm.addEventListener("submit", registrarPago);

  document.getElementById("modalidadPago")?.addEventListener("change", () => {
    actualizarVisibilidadFechaInicio();
  });
  document.getElementById("fechaCustom")?.addEventListener("input", actualizarImpacto);
  document.getElementById("fechaCustom")?.addEventListener("change", actualizarImpacto);
  medioPago.addEventListener("change", actualizarImpacto);
  empleado.addEventListener("change", actualizarImpacto);
  const fechaCobro = document.getElementById("fechaCobro");
  const ayer = new Date(`${fechaComercialISO()}T12:00Z`);
  ayer.setUTCDate(ayer.getUTCDate() - 1);
  fechaCobro.max = ayer.toISOString().slice(0, 10);
  document.getElementById("cobroAnterior").addEventListener("change", () => {
    actualizarVisibilidadFechaInicio();
    calcularTotalesConPreview();
  });
  document.getElementById("importeAcreditado").addEventListener("input", calcularTotalesConPreview);
  for (const campo of ["fechaCobro", "motivoRegistroTardio", "referenciaCobro"]) {
    document.getElementById(campo).addEventListener("change", actualizarImpacto);
    document.getElementById(campo).addEventListener("input", () => {
      vistaPrevia.actualizar(null);
      actualizarResumenCobro();
    });
  }

  buscarSocio.addEventListener("input", buscarSocioHandler);

  // Enter en búsqueda de socio selecciona el primero
  buscarSocio.addEventListener("keydown", async (e) => {
    if (e.key === "Enter") {
      e.preventDefault();
      const items = resultadosSocio.querySelectorAll("li");
      if (items.length > 0) {
        items[0].click();
      }
    }
  });

  document
    .getElementById("btnHome")
    ?.addEventListener("click", () => history.back());
  document.getElementById("btnLogout")?.addEventListener("click", logout);

  // Atajos de teclado
  document.addEventListener("keydown", atajoRegistrarPago);

  onTipoDetalleChange();

  // Foco inicial en búsqueda de socio
  buscarSocio?.focus();

  /* ===== PRESELECCIONAR SOCIO DESDE FICHA ===== */
  if (dniFromFicha) {
    await preseleccionarSocioDesdeFicha(dniFromFicha);
  }
}

export function destroy() {
  montada = false;
  vistaPrevia?.invalidar();
  detalles = [];
  socioSeleccionado = null;
  document.removeEventListener("keydown", atajoRegistrarPago);
}

function atajoRegistrarPago(e) {
  if (e.ctrlKey && e.key === "Enter" && !e.repeat) {
    e.preventDefault();
    document.getElementById("pagoForm")?.requestSubmit();
  }
}

async function preseleccionarSocioDesdeFicha(dni) {
  const res = await authFetch(`/socios/${dni}`);
  if (!res.ok) return;

  const socio = await res.json();
  if (!montada) return;
  socioSeleccionado = socio;
  buscarSocio.value = `${socioSeleccionado.nombre} (${socioSeleccionado.dni})`;
  buscarSocio.disabled = true;
  elegirModalidadInicial();
}

/* ================== CARGAS ================== */
async function cargarMediosPago() {
  const res = await authFetch("/mediosdepago");
  const data = await res.json();
  if (!montada) return;
  medioPago.innerHTML = `<option value="">Seleccione...</option>`;
  data.forEach((mp, index) => {
    const selected = index === 0 ? "selected" : ""; // Seleccionar el primero (generalmente Efectivo)
    medioPago.innerHTML += `<option value="${mp.idMedioPago}" ${selected}>${mp.nombre}</option>`;
  });
}

async function cargarProductos() {
  const res = await authFetch("/productos");
  productosCache = await res.json();
  if (!montada) return;
  producto.innerHTML = `<option value="">Seleccione...</option>`;
  productosCache.forEach(
    (p) =>
      (producto.innerHTML += `<option value="${p.idProducto}">${p.nombre}</option>`),
  );
}

async function cargarMembresias() {
  const res = await authFetch("/membresias");
  membresiasCache = await res.json();
  if (!montada) return;
  membresia.innerHTML = `<option value="">Seleccione...</option>`;
  membresiasCache.forEach(
    (m) =>
      (membresia.innerHTML += `<option value="${m.idMembresia}">${m.nombre}</option>`),
  );
}

async function cargarEmpleados() {
  const res = await authFetch("/empleados");
  const data = await res.json();
  if (!montada) return;
  empleado.innerHTML = `<option value="">Seleccione...</option>`;
  let primeroSeleccionado = false;
  data.forEach((e) => {
    if (e.activo) {
      const selected = !primeroSeleccionado ? "selected" : "";
      primeroSeleccionado = true;
      empleado.innerHTML += `<option value="${e.dni}" ${selected}>${e.nombre}</option>`;
    }
  });
}

async function cargarDescuentos() {
  const descuentoSelect = document.getElementById("descuento");
  if (!descuentoSelect) return;

  try {
    const res = await authFetch("/descuentos/activos");
    if (res.ok) {
      descuentosCache = await res.json();
      if (!montada) return;
      descuentoSelect.innerHTML = `<option value="">Ninguno</option>`;
      descuentosCache.forEach((d) => {
        descuentoSelect.innerHTML += `<option value="${d.idDescuento}">${d.nombre} (${d.porcentaje}%)</option>`;
      });
    }
  } catch (e) {
    console.error("Error al cargar descuentos", e);
  }
}

/* ================== BUSCAR SOCIO ================== */
async function buscarSocioHandler() {
  const q = buscarSocio.value.trim();

  socioSeleccionado = null;
  actualizarVisibilidadFechaInicio();

  if (q.length < 2) {
    resultadosSocio.classList.add("hidden");
    resultadosSocio.innerHTML = "";
    return;
  }

  const res = await authFetch(`/socios/search?q=${encodeURIComponent(q)}`);
  const socios = await res.json();
  if (!montada || buscarSocio.value.trim() !== q) return;

  resultadosSocio.innerHTML = "";

  socios.forEach((s) => {
    const li = document.createElement("li");
    li.className =
      "px-4 py-2 cursor-pointer hover:bg-gray-700 text-[var(--beige)] transition-colors duration-150 ease-in-out";
    li.textContent = `${s.nombre} (${s.dni})`;

    li.addEventListener("click", () => {
      socioSeleccionado = s;
      buscarSocio.value = `${s.nombre} (${s.dni})`;
      resultadosSocio.classList.add("hidden");
      elegirModalidadInicial();
    });

    resultadosSocio.appendChild(li);
  });

  resultadosSocio.classList.toggle("hidden", socios.length === 0);
}

/* ================== TIPO DETALLE ================== */
function onTipoDetalleChange() {
  productoGroup.classList.toggle("hidden", tipoDetalle.value !== "PRODUCTO");
  membresiaGroup.classList.toggle("hidden", tipoDetalle.value !== "MEMBRESIA");

  cantidad.value = tipoDetalle.value === "MEMBRESIA" ? 1 : cantidad.value;
  cantidad.disabled = tipoDetalle.value === "MEMBRESIA";

  producto.value = "";
  membresia.value = "";
  precio.value = "";
  precioMembresia.value = "";

  // Limpiar info de descuento visual al cambiar tipo
  const spanInfo = document.getElementById("infoDescuentoMembresia");
  if (spanInfo) spanInfo.textContent = "";

  // Mostrar/ocultar selector de fecha inicio según tipo
  // Bloquear descuento si es producto
  const descuentoSelect = document.getElementById("descuento");
  if (descuentoSelect) {
    descuentoSelect.disabled = tipoDetalle.value === "PRODUCTO" && !detalles.some(d => d.idMembresia != null);
    // Si cambia a Producto, resetear el descuento seleccionado
    if (descuentoSelect.disabled) {
      descuentoSelect.value = "";
    }
  }

  actualizarVisibilidadFechaInicio();
  // Actualizar HUD con los items ya en el carrito (sin preview ya que se limpiaron los precios)
  calcularTotales();
}

/* ================== PRECIOS ================== */
function cargarPrecioProducto() {
  const p = productosCache.find((p) => p.idProducto == producto.value);
  precio.value = p ? (p.precio ?? p.precioSugerido ?? 0) : 0;
}

function cargarPrecioMembresia() {
  const m = membresiasCache.find((m) => m.idMembresia == membresia.value);
  // Siempre usamos el precio BASE original
  let precioBase = m ? Number(m.precio ?? m.precioSugerido ?? 0) : 0;

  // Asignamos el precio base al input (SIN DESCUENTO)
  precioMembresia.value = precioBase;

  // Solo calculamos el descuento para mostrarlo visualmente en el texto
  actualizarInfoVisualDescuento(precioBase);
}

function actualizarInfoVisualDescuento(precioBase) {
  const descuentoSelect = document.getElementById("descuento");
  const spanInfo = document.getElementById("infoDescuentoMembresia");

  if (!spanInfo) return;

  spanInfo.textContent = "";

  if (descuentoSelect && descuentoSelect.value && precioBase > 0) {
    const descId = Number(descuentoSelect.value);
    const descObj = descuentosCache.find((d) => d.idDescuento === descId);

    if (descObj) {
      const montoDesc = (precioBase * descObj.porcentaje) / 100;
      const precioFinalEstimado = precioBase - montoDesc;
      spanInfo.innerHTML = `<span class="text-green-400">-${descObj.porcentaje}% ($${montoDesc.toFixed(2)})</span> <span class="text-gray-400">→ Final: $${precioFinalEstimado.toFixed(2)}</span>`;
    }
  }
}

// Tambien debemos actualizar el precio al cambiar el descuento
function actualizarPrecioMembresiaPorDescuento() {
  // 1. Actualizar la info visual del input de membresía (si hay una seleccionada)
  if (tipoDetalle.value === "MEMBRESIA" && precioMembresia.value) {
    const precioActual = Number(precioMembresia.value);
    actualizarInfoVisualDescuento(precioActual);
  } else {
    const spanInfo = document.getElementById("infoDescuentoMembresia");
    if (spanInfo) spanInfo.textContent = "";
  }

  // 2. Recalcular totales con preview (incluye el item seleccionado aunque no se haya agregado)
  calcularTotalesConPreview();
}

/* ================== DETALLES ================== */
function agregarDetalle() {
  const tipo = tipoDetalle.value;
  let precioUnitario;

  if (tipo === "PRODUCTO") {
    if (!producto.value) return Alerta.warning("Seleccione un producto");
    precioUnitario = Number(precio.value);
  } else {
    if (!membresia.value) return Alerta.warning("Seleccione una membresía");
    precioUnitario = Number(precioMembresia.value);
  }

  if (!precioUnitario || precioUnitario <= 0)
    return Alerta.error("El ítem seleccionado no tiene precio");

  let detalle;
  if (tipo === "PRODUCTO") {
    detalle = {
      idProducto: Number(producto.value),
      cantidad: Number(cantidad.value),
      precioUnitario,
    };
  } else {
    detalle = {
      idSocio: socioSeleccionado ? socioSeleccionado.dni : null,
      idMembresia: Number(membresia.value),
      cantidad: 1,
      precioUnitario,
    };
  }

  detalles.push(detalle);

  // Limpiar los inputs después de agregar el detalle
  producto.value = "";
  membresia.value = "";
  cantidad.value = 1;
  precio.value = "";
  precioMembresia.value = "";
  renderDetalles();
}

/* Ocultar tabla si no hay detalles */
function renderDetalles() {
  const tableContainer = document.getElementById("tableContainer");
  if (detalles.length === 0) {
    if (tableContainer) tableContainer.classList.add("hidden");
  } else {
    if (tableContainer) tableContainer.classList.remove("hidden");

    renderTabla(
      detallesBody,
      detalles,
      [
        (d) => (d.idProducto ? "Producto" : "Membresía"),
        (d) =>
          d.idProducto
            ? (productosCache.find((p) => p.idProducto === d.idProducto)
                ?.nombre ?? "Desconocido")
            : (membresiasCache.find((m) => m.idMembresia === d.idMembresia)
                ?.nombre ?? "Desconocido"),
        (d) => d.cantidad,
        (d) => `$${d.precioUnitario}`,
      ],
      (d, i) => {
        const btn = document.createElement("button");
        btn.type = "button";
        btn.className =
          "text-[var(--orange)] font-medium hover:text-white transition-colors bg-[var(--orange)]/10 hover:bg-[var(--orange)] rounded-lg px-3 py-1";
        btn.textContent = "Eliminar";
        btn.addEventListener("click", () => {
          detalles.splice(i, 1);
          renderDetalles();
        });
        return btn;
      },
    );

    // FIX: Override `renderTabla` hardcoded bg-gray classes so it looks like a modern glass-card edge-to-edge table
    const rows = detallesBody.querySelectorAll("tr");
    rows.forEach((row, i) => {
      row.className = "hover:bg-white/5 transition-colors duration-150";
      const cells = row.querySelectorAll("td");
      cells.forEach((td, index) => {
        td.className = "py-3 px-4 text-[var(--beige)]";
        if (index === 2 || index === 4) td.classList.add("text-center");
        if (index === 3) td.classList.add("text-right");
      });
    });
  }
  calcularTotalesConPreview();
  actualizarVisibilidadFechaInicio();
}

function calcularTotales() {
  const descuentoSelect = document.getElementById("descuento");
  const lblSubtotal = document.getElementById("lblSubtotal");
  const lblDescuento = document.getElementById("lblDescuento");
  const lblTotal = document.getElementById("lblTotal");

  // 1. Calcular Subtotal
  const subtotal = detalles.reduce(
    (acc, d) => acc + d.cantidad * d.precioUnitario,
    0,
  );

  // 2. Calcular Descuento (Solo sobre membresías)
  let descuentoMonto = 0;

  if (descuentoSelect && descuentoSelect.value) {
    const descId = Number(descuentoSelect.value);
    const descObj = descuentosCache.find((d) => d.idDescuento === descId);

    if (descObj) {
      // Filtrar solo ítems de tipo Membresía
      // En el frontend, d.idProducto existe para productos, y d.idMembresia para membresías.
      const montoMembresias = detalles
        .filter((d) => d.idMembresia != null)
        .reduce((acc, d) => acc + d.cantidad * d.precioUnitario, 0);

      const porcentaje = descObj.porcentaje;

      if (montoMembresias > 0) {
        descuentoMonto = (montoMembresias * porcentaje) / 100;
      }
    }
  }

  const total = subtotal - descuentoMonto;

  // 3. Render
  const formatter = new Intl.NumberFormat("es-AR", {
    style: "currency",
    currency: "ARS",
  });
  if (lblSubtotal) lblSubtotal.textContent = formatter.format(subtotal);
  if (lblDescuento)
    lblDescuento.textContent = "-" + formatter.format(descuentoMonto);
  if (lblTotal) lblTotal.textContent = formatter.format(total);
}

/**
 * Calculates a LIVE preview of the totals (cart + currently selected item).
 * This runs on every item/quantity/discount change so the user sees the
 * running total without needing to click "Añadir".
 */
function calcularTotalesConPreview() {
  const tipo = tipoDetalle?.value;
  let precioPreview = 0;
  let cantidadPreview = 1;
  let esMembresia = false;

  if (tipo === "PRODUCTO" && producto?.value) {
    precioPreview = Number(precio?.value ?? 0);
    cantidadPreview = Number(cantidad?.value ?? 1);
    esMembresia = false;
  } else if (tipo === "MEMBRESIA" && membresia?.value) {
    precioPreview = Number(precioMembresia?.value ?? 0);
    cantidadPreview = 1;
    esMembresia = true;
  }

  // Build a virtual combined list: committed cart + preview item
  const todoDetalles = [
    ...detalles,
    ...(precioPreview > 0
      ? [{ cantidad: cantidadPreview, precioUnitario: precioPreview, idMembresia: esMembresia ? Number(membresia.value) : undefined, idProducto: !esMembresia ? Number(producto.value) : undefined }]
      : []),
  ].map(detalle => importeParaDetalle(detalle));

  const descuentoSelect = document.getElementById("descuento");
  const lblSubtotal = document.getElementById("lblSubtotal");
  const lblDescuento = document.getElementById("lblDescuento");
  const lblTotal = document.getElementById("lblTotal");

  // 1. Calcular subtotal de todos los detalles (incluyendo preview)
  const subtotalPreview = todoDetalles.reduce(
    (acc, d) => acc + d.cantidad * d.precioUnitario,
    0,
  );

  // 2. Calcular descuento (SOLO sobre membresías)
  let descuentoMontoPreview = 0;
  if (!registroTardioActivo() && descuentoSelect && descuentoSelect.value) {
    const descId = Number(descuentoSelect.value);
    const descObj = descuentosCache.find((d) => d.idDescuento === descId);
    if (descObj) {
      // Filtrar solo membresías (detalles con idMembresia)
      const montoMembresias = todoDetalles
        .filter((d) => d.idMembresia != null)
        .reduce((acc, d) => acc + d.cantidad * d.precioUnitario, 0);
      if (montoMembresias > 0) {
        descuentoMontoPreview = (montoMembresias * descObj.porcentaje) / 100;
      }
    }
  }

  // 3. Calcular total final = subtotal - descuento
  const totalPreview = subtotalPreview - descuentoMontoPreview;

  // 4. Renderizar los totales
  const formatter = new Intl.NumberFormat("es-AR", {
    style: "currency",
    currency: "ARS",
  });
  if (lblSubtotal) lblSubtotal.textContent = formatter.format(subtotalPreview);
  if (lblDescuento) lblDescuento.textContent = "-" + formatter.format(descuentoMontoPreview);
  if (lblTotal) lblTotal.textContent = formatter.format(totalPreview);
  actualizarImpacto();
}

function detalleSeleccionado() {
  const tipo = tipoDetalle.value;
  if (tipo === "PRODUCTO" && producto.value) {
    return {
      idProducto: Number(producto.value),
      cantidad: Number(cantidad.value),
      precioUnitario: Number(precio.value),
    };
  }
  if (tipo === "MEMBRESIA" && membresia.value) {
    return {
      idSocio: socioSeleccionado ? socioSeleccionado.dni : null,
      idMembresia: Number(membresia.value),
      cantidad: 1,
      precioUnitario: Number(precioMembresia.value),
    };
  }
  return null;
}

function armarComando() {
  const seleccionado = detalleSeleccionado();
  const items = (seleccionado ? [...detalles, seleccionado] : detalles).map(importeParaDetalle);
  const tieneMembresia = items.some(d => d.idMembresia != null);
  const modalidadInicio = tieneMembresia ? document.getElementById("modalidadPago").value : null;
  return {
    estado: "PAGADO",
    dniSocio: socioSeleccionado?.dni ?? null,
    idMedioPago: Number(medioPago.value),
    dniEmpleado: empleado.value,
    idDescuento: registroTardioActivo() ? null : Number(document.getElementById("descuento").value) || null,
    fechaInicioMembresia: modalidadInicio === "PERSONALIZADA" ? document.getElementById("fechaCustom").value : null,
    detalles: items,
    ...(tieneMembresia && { modalidadInicio }),
    ...(registroTardioActivo() && {
      fechaCobro: document.getElementById("fechaCobro").value,
      motivoRegistroTardio: document.getElementById("motivoRegistroTardio").value.trim(),
      referenciaCobro: document.getElementById("referenciaCobro").value.trim() || null,
    }),
  };
}

function importeParaDetalle(detalle) {
  return registroTardioActivo() && detalle.idMembresia != null
    ? { ...detalle, precioUnitario: Number(document.getElementById("importeAcreditado").value) }
    : detalle;
}

function registroTardioActivo() {
  return !document.getElementById("registroTardio").hidden && document.getElementById("cobroAnterior").checked;
}

function actualizarResumenCobro() {
  const fecha = document.getElementById("fechaCobro").value;
  document.getElementById("resumenFechaCobro").textContent = registroTardioActivo()
    ? `Fecha del cobro: ${fecha ? formatDate(fecha) : "por indicar"}`
    : "Fecha del cobro: hoy";
}

function actualizarImpacto() {
  actualizarResumenCobro();
  const comando = armarComando();
  if (!registroTardioActivo() && !coberturaAnteriorHabilitada && comando.fechaInicioMembresia
      && comando.fechaInicioMembresia < fechaComercialISO()) {
    vistaPrevia.actualizar(null);
    return;
  }
  const lista = comando.detalles.length && comando.idMedioPago && comando.dniEmpleado &&
    (!comando.modalidadInicio || comando.dniSocio &&
     (comando.modalidadInicio !== "PERSONALIZADA" || comando.fechaInicioMembresia)) &&
    (!registroTardioActivo() || comando.fechaCobro && comando.motivoRegistroTardio &&
      document.getElementById("importeAcreditado").value && document.getElementById("importeAcreditado").validity.valid);
  vistaPrevia.actualizar(lista ? comando : null);
}

/* ================== SUBMIT ================== */
async function registrarPago(e) {
  e.preventDefault();

  if (isSubmitting) return;
  const formulario = document.getElementById("pagoForm");

  const data = armarComando();
  if (data.detalles.length === 0)
    return Alerta.warning("El pago debe tener al menos un detalle");
  if (data.detalles.some(d => !(d.precioUnitario > 0)))
    return Alerta.warning("Hay un ítem sin precio.");

  if (data.modalidadInicio && !data.dniSocio) {
    return Alerta.warning("Seleccioná un socio antes de registrar un pago de membresía");
  }
  if (data.modalidadInicio === "PERSONALIZADA" && !data.fechaInicioMembresia) {
    return Alerta.warning("Seleccioná una fecha de inicio personalizada.");
  }
  if (registroTardioActivo() && (!data.fechaCobro || !data.motivoRegistroTardio)) {
    return Alerta.warning("Indicá la fecha del cobro y el motivo del registro tardío.");
  }

  if (!medioPago.value) return Alerta.warning("Seleccione un medio de pago");

  const btnSubmit =
    document.querySelector('button[type="submit"][form="pagoForm"]') ||
    pagoForm.querySelector('button[type="submit"]');
  const originalBtnHtml = btnSubmit ? btnSubmit.innerHTML : "";

  isSubmitting = true;
  if (btnSubmit) {
    btnSubmit.disabled = true;
    btnSubmit.innerHTML = `
      <svg class="animate-spin -ml-1 mr-2 h-4 w-4 text-white inline-block" fill="none" viewBox="0 0 24 24">
        <circle class="opacity-25" cx="12" cy="12" r="10" stroke="currentColor" stroke-width="4"></circle>
        <path class="opacity-75" fill="currentColor" d="M4 12a8 8 0 018-8V0C5.373 0 0 5.373 0 12h4zm2 5.291A7.962 7.962 0 014 12H0c0 3.042 1.135 5.824 3 7.938l3-2.647z"></path>
      </svg>
      <span>Procesando...</span>
    `;
  }

  try {
    const resultado = await registrarPagoConCobertura({
      slot: "pago", comando: data, transport: authFetch, alertas: Alerta, panel: document.getElementById("impactoPago"),
      vistaPrevia, medio: medioPago.selectedOptions[0]?.textContent,
    });
    if (!resultado) return;
    if (resultado.estado === "ANULADO" || resultado.estado === "ELIMINADO")
      Alerta.warning(`La operación ya existía y el pago está ${resultado.estado.toLowerCase()}.`);
    else Alerta.success("Pago registrado correctamente");
    if (formulario?.isConnected === false) return;

    detalles = [];
    socioSeleccionado = null;
    buscarSocio.value = "";
    buscarSocio.disabled = false;
    resultadosSocio.innerHTML = "";
    resultadosSocio.classList.add("hidden");
    document.getElementById("fechaInicioGroup").classList.add("hidden");

    renderDetalles();
    pagoForm.reset();
    document.getElementById("descuento").value = "";
    document.getElementById("infoDescuentoMembresia").textContent = ""; // Limpiar info descuento
    calcularTotales();
    onTipoDetalleChange();
  } catch {
    Alerta.error("No se pudo conectar con el servidor");
  } finally {
    isSubmitting = false;
    if (btnSubmit) {
      btnSubmit.disabled = false;
      btnSubmit.innerHTML = originalBtnHtml;
    }
  }
}

/* ================== FECHA INICIO MEMBRESÍA ================== */
function elegirModalidadInicial() {
  document.getElementById("modalidadPago").value = modalidadPredeterminada(socioSeleccionado);
  document.getElementById("fechaCustom").value = "";
  actualizarVisibilidadFechaInicio();
}

function actualizarVisibilidadFechaInicio() {
  const grupo = document.getElementById("fechaInicioGroup");
  if (!grupo) return;
  const tieneMembresia = tipoDetalle.value === "MEMBRESIA" || detalles.some(d => d.idMembresia != null);
  const mostrar = Boolean(socioSeleccionado && tieneMembresia);
  grupo.classList.toggle("hidden", !mostrar);
  document.getElementById("registroTardio").hidden = !(mostrar && getCurrentUser()?.rol === "ADMIN");
  const campos = document.getElementById("camposCobroAnterior");
  campos.hidden = !registroTardioActivo();
  campos.querySelectorAll("input, textarea").forEach(campo => { campo.disabled = campos.hidden; });
  document.getElementById("descuento").disabled = registroTardioActivo() || !tieneMembresia;
  document.getElementById("fechaCustom").min = registroTardioActivo() || coberturaAnteriorHabilitada ? "" : fechaComercialISO();
  ajustarFechaPersonalizada(mostrar ? document.getElementById("modalidadPago").value : null,
    document.getElementById("fechaCustom"));
  actualizarImpacto();
}
