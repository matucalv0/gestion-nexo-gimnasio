import { checkAuth, getCurrentUser } from "../auth/auth.js";
import { authFetch } from "../api/api.js";
import { Alerta } from "../ui/alerta.js";
import { confirmarAccion } from "../ui/confirmacion.js";
import { fechaComercialISO, formatDate } from "../utils/date-utils.js";
import { navigateTo, getRouteParams } from "../utils/navigate.js";
import { createFinancialIntent, completeFinancialIntent, pendingFinancialIntents } from "../utils/financial-intent.js";
import { ajustarFechaPersonalizada, crearVistaPreviaCobertura, formatImporte, mensajeReversion, modalidadPredeterminada, permiteCoberturaAnterior, recuperarPagosPendientes, registrarPagoConCobertura, textoParaAlerta, textoReversion } from "../utils/pago-cobertura.js";

checkAuth();
const API_URL = "/socios";
const formatoRegistroCobro = new Intl.DateTimeFormat("es-AR", {
  dateStyle: "short", timeStyle: "short", timeZone: "America/Argentina/Buenos_Aires",
});

// Estado global
let membresiaActual = null;
let membresiasDisponibles = [];
let pagoAAnular = null;

let cacheSocioFetch = null;
let cacheDni = null;
let cachePagos;

function getSocioFetch(dni) {
  if (cacheDni !== dni) {
    cacheSocioFetch = null;
    cacheDni = dni;
  }
  if (!cacheSocioFetch) cacheSocioFetch = authFetch(`${API_URL}/${dni}`);
  return cacheSocioFetch.then((res) => res.clone());
}

function invalidarCaches() {
  cacheSocioFetch = null;
  cachePagos = null;
}

let _currentDni = null;
let vistaRenovacion;
let datosRenovacion;
let filtroMembresias;
let coberturaAnteriorHabilitada = false;

export async function init() {
  const params = getRouteParams();
  const dni = params.get("dni");
  _currentDni = dni;

  if (!dni) {
    Alerta.error("Socio inválido");
    return;
  }
  invalidarCaches();
  datosRenovacion = null;
  filtroMembresias = null;
  vistaRenovacion = crearVistaPreviaCobertura(document.getElementById("impactoRenovacion"), authFetch);
  await recuperarPagosPendientes(`renovacion.${dni}`, authFetch, Alerta, document.getElementById("impactoRenovacion"));
  if (_currentDni !== dni) return;
  coberturaAnteriorHabilitada = await permiteCoberturaAnterior(authFetch);
  if (_currentDni !== dni) return;
  document.getElementById("fechaRenovacion").min = coberturaAnteriorHabilitada ? "" : fechaComercialISO();
  mostrarCorreccionesPendientes(dni);

  // Botones
  document
    .getElementById("btnVolver")
    ?.addEventListener("click", () => history.back());
  document
    .getElementById("btnEditar")
    ?.addEventListener("click", () => navigateTo("editar-socio", { dni }));
  document
    .getElementById("btnRegistrarPago")
    ?.addEventListener("click", () => navigateTo("registrar-pago", { dni }));
  document
    .getElementById("btnRenovarMembresia")
    ?.addEventListener("click", abrirRenovacion);
  document.getElementById("btnRevisarRenovacion").addEventListener("click", () => renovarMembresia(dni));
  document.getElementById("modalidadRenovacion")?.addEventListener("change", () => {
    sincronizarFechaRenovacion();
    actualizarImpactoRenovacion();
  });
  document.getElementById("fechaRenovacion")?.addEventListener("input", actualizarImpactoRenovacion);
  document.getElementById("fechaRenovacion")?.addEventListener("change", actualizarImpactoRenovacion);

  // Modal de anulación
  document
    .getElementById("btnCancelarAnular")
    ?.addEventListener("click", cerrarModalAnular);
  document
    .getElementById("btnConfirmarAnular")
    ?.addEventListener("click", () => confirmarAnularPago(dni));
  document
    .getElementById("modalAnularPago")
    ?.querySelector(".modal-backdrop")
    ?.addEventListener("click", cerrarModalAnular);

  await Promise.all([
    cargarMembresiasDisponibles().then(() => cargarMembresiaVigente(dni)),
    cargarKPIs(dni),
    cargarSocio(dni),
    cargarRutinaActiva(dni),
    cargarHistorialPagos(dni),
  ]).catch((err) => console.error("Error en carga inicial de socio", err));
}

export function destroy() {
  _currentDni = null;
  vistaRenovacion?.invalidar();
}

async function cargarMembresiasDisponibles() {
  try {
    const res = await authFetch("/membresias");
    membresiasDisponibles = await res.json();
  } catch (err) {
    console.error("Error cargando membresías:", err);
  }
}

async function abrirRenovacion() {
  const opciones = document.getElementById("opcionesRenovacion");
  if (!opciones.hidden) {
    document.getElementById("modalidadRenovacion").focus();
    return;
  }
  const boton = document.getElementById("btnRenovarMembresia");
  const revisar = document.getElementById("btnRevisarRenovacion");
  opciones.hidden = false;
  document.getElementById("modalidadRenovacion").focus();
  boton.disabled = revisar.disabled = true;
  try {
    const [empleados, medios] = await Promise.all(["/empleados", "/mediosdepago"].map(async ruta => {
      const res = await authFetch(ruta);
      if (!res.ok) throw new Error();
      return res.json();
    }));
    if (!opciones.isConnected || opciones.hidden) return;
    const empleado = empleados.find(e => e.activo);
    const medio = medios[0];
    if (!empleado || !medio) throw new Error();
    datosRenovacion = { empleado, medio };
    revisar.disabled = false;
    actualizarImpactoRenovacion();
  } catch {
    if (!opciones.isConnected) return;
    opciones.hidden = true;
    Alerta.error("No se pudo preparar la renovación. Revisá el personal y los medios de pago disponibles.");
  } finally {
    boton.disabled = false;
  }
}

function comandoRenovacion() {
  if (!datosRenovacion || !membresiaActual) return null;
  const modalidadInicio = document.getElementById("modalidadRenovacion").value;
  const fechaInicioMembresia = modalidadInicio === "PERSONALIZADA" ? document.getElementById("fechaRenovacion").value : null;
  if (modalidadInicio === "PERSONALIZADA" && !fechaInicioMembresia) return null;
  if (!coberturaAnteriorHabilitada && fechaInicioMembresia && fechaInicioMembresia < fechaComercialISO()) return null;
  return {
    estado: "PAGADO",
    dniSocio: _currentDni,
    idMedioPago: datosRenovacion.medio.idMedioPago,
    dniEmpleado: datosRenovacion.empleado.dni,
    modalidadInicio,
    fechaInicioMembresia,
    detalles: [{
      idMembresia: membresiaActual.idMembresia,
      cantidad: 1,
      precioUnitario: membresiaActual.precioSugerido,
    }],
  };
}

function actualizarImpactoRenovacion() {
  vistaRenovacion.actualizar(comandoRenovacion());
}

async function renovarMembresia(dni) {
  const btn = document.getElementById("btnRevisarRenovacion");
  if (btn.disabled) return;
  const pagoData = comandoRenovacion();
  if (!pagoData) return Alerta.warning("Seleccioná una fecha de inicio.");

  try {
    btn.disabled = true;
    const resultado = await registrarPagoConCobertura({
      slot: `renovacion.${dni}`, comando: pagoData, transport: authFetch, alertas: Alerta,
      panel: document.getElementById("impactoRenovacion"),
      vistaPrevia: vistaRenovacion,
      medio: datosRenovacion.medio.nombre,
    });
    if (!resultado) return;
    if (resultado.estado === "ANULADO" || resultado.estado === "ELIMINADO")
      Alerta.warning(`La operación ya existía y el pago está ${resultado.estado.toLowerCase()}.`);
    else Alerta.success("Renovación registrada.");
    if (_currentDni === dni) await actualizarCoberturaYPagos(dni);
  } catch (err) {
    console.error("Error renovando membresía:", err);
    Alerta.error("No se pudo preparar la renovación.");
  } finally {
    btn.disabled = false;
  }
}

function sincronizarFechaRenovacion() {
  ajustarFechaPersonalizada(document.getElementById("modalidadRenovacion").value,
    document.getElementById("fechaRenovacion"));
}

async function actualizarCoberturaYPagos(dni) {
  invalidarCaches();
  await Promise.all([cargarKPIs(dni), cargarMembresiaVigente(dni), cargarHistorialPagos(dni)]);
}

function textoDias(dias) {
  if (dias == null) return "Sin fecha definida";
  return `${dias} ${dias === 1 ? "día" : "días"}`;
}

async function cargarKPIs(dni) {
  try {
    const resSocio = await getSocioFetch(dni);
    const socio = await resSocio.json();
    if (_currentDni !== dni) return;

    const activo = socio.tieneMembresiaVigente === true;

    // Actualizar Status Badge en Hero
    const statusBadge = document.getElementById("statusBadge");
    const statusText = document.getElementById("statusText");
    if (activo) {
      statusBadge.className = "status-badge status-badge-success";
    } else {
      statusBadge.className = "status-badge status-badge-danger";
    }
    statusText.textContent = activo ? "COBERTURA VIGENTE" : "SIN COBERTURA ACTUAL";

    document.getElementById("diasCoberturaContinua").textContent = textoDias(socio.diasCoberturaContinua);
    document.getElementById("finCoberturaContinua").textContent =
      socio.finCoberturaContinua ? `Hasta el ${formatDate(socio.finCoberturaContinua)}` : "";
    document.getElementById("expiryDate").textContent = formatDate(socio.fechaVencimientoMembresia);
    document.getElementById("expiryDays").textContent = textoDias(socio.diasRestantes);
    document.getElementById("expiryInfo").classList.toggle("hidden", !activo);
    const disponible = document.getElementById("cupoDisponible");
    const unidad = document.getElementById("cupoUnidad");
    const usado = document.getElementById("cupoUtilizado");
    disponible.textContent = activo ? "Consultando…" : "Sin cobertura actual";
    unidad.textContent = usado.textContent = "";
    if (activo) {
      const cupo = await authFetch(`${API_URL}/${dni}/asistencias-disponibles`);
      if (cupo.ok) {
        const { disponibles, utilizadas } = await cupo.json();
        disponible.textContent = disponibles === 2147483647 ? "Ilimitadas" : String(disponibles);
        unidad.textContent = disponibles === 2147483647 ? "" : disponibles === 1 ? "asistencia disponible" : "asistencias disponibles";
        if (utilizadas != null) usado.textContent = `${utilizadas} ${utilizadas === 1 ? "asistencia utilizada" : "asistencias utilizadas"} en el cupo vigente`;
      } else {
        disponible.textContent = "No se pudo consultar";
      }
    }

    const resVisitas = await authFetch(`/asistencias/estadisticas/semana-actual?q=${dni}`);
    const visitas = resVisitas.ok ? await resVisitas.json().catch(() => 0) : null;
    if (_currentDni !== dni) return;
    document.getElementById("kpiVisitas").querySelector("p:last-child").textContent = visitas ?? "—";
  } catch (err) {
    console.error("Error al cargar KPIs:", err);
  }
}

async function cargarMembresiaVigente(dni) {
  if (_currentDni !== dni) return;
  const container = document.getElementById("membresiaContainer");
  const btnRenovar = document.getElementById("btnRenovarMembresia");
  const opciones = document.getElementById("opcionesRenovacion");
  btnRenovar.classList.add("hidden");
  opciones.hidden = true;
  vistaRenovacion.actualizar(null);
  datosRenovacion = null;
  membresiaActual = null;
  try {
    const [resSocio, resContratos, pagos] = await Promise.all([
      getSocioFetch(dni), authFetch(`${API_URL}/${dni}/membresias`), getPagosSocio(dni),
    ]);
    if (!resSocio.ok || !resContratos.ok) throw new Error("No se pudieron consultar los contratos");
    const [socio, contratos] = await Promise.all([resSocio.json(), resContratos.json()]);
    if (_currentDni !== dni) return;
    const proxima = socio.contratacionesFuturas?.[0];
    document.getElementById("proximaCobertura").textContent = proxima
      ? `Próxima: ${proxima.nombreMembresia ?? "Plan"} · desde el ${formatDate(proxima.fechaInicio)}`
      : "";

    const vigentes = contratos.filter(c => c.estadoCobertura === "VIGENTE");
    const futuras = contratos.filter(c => c.estadoCobertura === "FUTURA");
    const historicas = contratos.filter(c => !vigentes.includes(c) && !futuras.includes(c)).reverse();
    renderFiltrosMembresias(dni, { vigentes, futuras, historicas }, pagos ?? []);

    const plan = vigentes.find(c => c.nombreMembresia === socio.nombreMembresia)
      ?? vigentes[0] ?? proxima ?? historicas.find(c => c.estadoCobertura === "VENCIDA");
    membresiaActual = membresiasDisponibles.find(m => m.idMembresia === plan?.idMembresia && m.activo !== false) ?? null;
    const yaTieneFuturas = !vigentes.length && futuras.length > 0;
    const priorizarRenovacion = Boolean(membresiaActual) && !yaTieneFuturas;
    const btnPago = document.getElementById("btnRegistrarPago");
    btnRenovar.classList.toggle("btn-primary", priorizarRenovacion);
    btnRenovar.classList.toggle("btn-secondary", !priorizarRenovacion);
    btnPago.classList.toggle("btn-primary", !membresiaActual && !yaTieneFuturas);
    btnPago.classList.toggle("btn-secondary", Boolean(membresiaActual) || yaTieneFuturas);
    if (membresiaActual) {
      btnRenovar.classList.remove("hidden");
      btnRenovar.querySelector("#btnRenovarTexto").textContent = "Renovación rápida";
      document.getElementById("tituloRenovacion").textContent = `Renovar ${membresiaActual.nombre}`;
      document.getElementById("modalidadRenovacion").value = modalidadPredeterminada(socio);
      document.getElementById("fechaRenovacion").value = "";
      sincronizarFechaRenovacion();
    }
  } catch (err) {
    console.error("Error al consultar contratos:", err);
    container.textContent = "No se pudieron cargar las membresías.";
  }
}

function renderFiltrosMembresias(dni, grupos, pagos) {
  const nombres = { vigentes: "Vigente", futuras: "Futuras", historicas: "Historial" };
  const mensajes = { vigentes: "El socio no tiene cobertura vigente.", futuras: "No hay membresías programadas.", historicas: "Todavía no hay membresías en el historial." };
  const filtros = [...document.querySelectorAll("#filtrosMembresias button")];
  const mas = document.getElementById("btnMasMembresias");
  const container = document.getElementById("membresiaContainer");
  const cantidadPorPagina = 6;
  let visibles = cantidadPorPagina;
  filtroMembresias ??= !grupos.vigentes.length && grupos.futuras.length ? "futuras" : "vigentes";
  const mostrar = () => {
    for (const boton of filtros) {
      const grupo = boton.dataset.filtro;
      boton.textContent = `${nombres[grupo]} (${grupos[grupo].length})`;
      boton.setAttribute("aria-pressed", grupo === filtroMembresias);
    }
    container.replaceChildren();
    const lista = grupos[filtroMembresias];
    if (!lista.length) {
      const mensaje = document.createElement("p");
      mensaje.className = "text-sm text-gray-400 py-3";
      mensaje.textContent = mensajes[filtroMembresias];
      container.append(mensaje);
    }
    const agregar = (desde) => {
      for (const contrato of lista.slice(desde, visibles)) {
        const card = renderMembresiaCard(container, contrato, pagos);
        if (filtroMembresias !== "futuras") continue;
        if (getCurrentUser()?.rol !== "ADMIN") {
          explicarAdelanto(card, "Solo un administrador puede adelantar una membresía.");
        } else if (grupos.vigentes.length) {
          explicarAdelanto(card, "El adelanto está disponible cuando no hay cobertura vigente.");
        } else if (contrato !== lista[0]) {
          explicarAdelanto(card, "Solo se puede adelantar la primera membresía futura.");
        } else {
          void habilitarReprogramacion(card, dni, contrato.idSm, grupos.futuras);
        }
      }
      mas.hidden = visibles >= lista.length;
    };
    agregar(0);
    mas.onclick = () => {
      const desde = visibles;
      visibles += cantidadPorPagina;
      agregar(desde);
    };
  };
  for (const boton of filtros) {
    boton.onclick = () => {
      filtroMembresias = boton.dataset.filtro;
      visibles = cantidadPorPagina;
      mostrar();
    };
  }
  mostrar();
}

function renderMembresiaCard(container, contrato, pagos) {
  const estados = { VIGENTE: "Vigente", FUTURA: "Programada", VENCIDA: "Vencida", DESACTIVADA: "Desactivada" };
  const congelado = contrato.duracionContratada != null;
  const card = document.createElement("article");
  card.className = "ficha-periodo text-sm space-y-1";
  card.dataset.contrato = contrato.idSm;
  card.dataset.estado = contrato.estadoCobertura;
  const cabecera = document.createElement("header");
  const titulo = document.createElement("h3");
  titulo.textContent = contrato.nombreMembresia || "Plan sin nombre";
  const estado = document.createElement("span");
  estado.className = "text-xs text-gray-400";
  estado.textContent = estados[contrato.estadoCobertura] || "Estado sin informar";
  cabecera.append(titulo, estado);
  const periodo = document.createElement("p");
  const inicio = Date.parse(contrato.fechaInicio);
  const fin = Date.parse(contrato.fechaHasta);
  const duracion = fin >= inicio ? Math.round((fin - inicio) / 86_400_000) + 1 : null;
  periodo.textContent = `${formatDate(contrato.fechaInicio)} a ${contrato.fechaHasta ? formatDate(contrato.fechaHasta) : "sin vencimiento definido"}${duracion ? ` · ${textoDias(duracion)}` : ""}`;
  const precio = document.createElement("p");
  precio.className = "text-gray-400";
  const vinculados = pagos.filter(pago => pago.estado === "PAGADO" && pago.detalles?.some(d => d.idSm === contrato.idSm));
  const pago = vinculados.length === 1 ? vinculados[0] : null;
  if (pago?.monto != null && pago.detalles.length === 1 && pago.detalles[0].cantidad === 1) {
    precio.textContent = `Abonado: ${formatImporte(pago.monto)}`;
  } else {
    const referencia = pago?.detalles.length > 1
      ? ` · Pago mixto #${pago.idPago}${pago.monto != null ? ` (${formatImporte(pago.monto)} en total)` : ""}`
      : "";
    precio.textContent = contrato.precio != null ? `Precio al contratar: ${formatImporte(contrato.precio)}${referencia}`
      : `Importe individual sin verificar${referencia}`;
  }
  const detalles = document.createElement("details");
  detalles.className = "text-xs text-gray-400";
  const etiqueta = document.createElement("summary");
  etiqueta.textContent = "Condiciones de la membresía";
  const condiciones = document.createElement("p");
  condiciones.textContent = congelado
    ? `Período acordado: ${formatDate(contrato.inicioContratado)} a ${formatDate(contrato.finContratado)} (${textoDias(contrato.duracionContratada)}). ${contrato.tipoContratado ?? "Tipo sin informar"}. Cupo: ${contrato.cupoSemanalContratado ? `${contrato.cupoSemanalContratado} por semana como base del cupo total` : "ilimitado"}.`
    : "Las condiciones originales no quedaron registradas. Para el cupo se considera el plan asociado y la duración efectiva.";
  detalles.append(etiqueta, condiciones);
  card.append(cabecera, periodo, precio, detalles);
  if (pago && getCurrentUser()?.rol === "ADMIN" && contrato.activo
      && contrato.fechaInicio && contrato.fechaHasta) {
    agregarCorreccionCobertura(card, contrato);
  }
  container.append(card);
  return card;
}

function agregarCorreccionCobertura(card, contrato) {
  const dni = _currentDni;
  const slot = slotCorreccion(dni);
  const ruta = `${API_URL}/${encodeURIComponent(dni)}/membresias/${contrato.idSm}/correccion-cobertura`;
  const panel = document.createElement("details");
  panel.className = "ficha-correccion mt-2";
  panel.innerHTML = `
    <summary class="text-sm">Corregir fechas de cobertura</summary>
    <form class="space-y-2 mt-2">
      <p class="text-xs text-gray-400">Para corregir un inicio anterior a hoy. Conserva el pago y no modifica otros períodos.</p>
      <label class="block">Inicio correcto <input name="inicio" type="date" class="form-input" required></label>
      <label class="block">Motivo <textarea name="motivo" class="form-input" rows="2" maxlength="500" required></textarea></label>
      <p role="status" class="impacto-cobertura" hidden></p>
      <button type="submit" class="btn-secondary">Revisar corrección</button>
    </form>`;
  const formulario = panel.querySelector("form");
  const inicio = formulario.elements.inicio;
  const ayer = new Date(`${fechaComercialISO()}T12:00Z`);
  ayer.setUTCDate(ayer.getUTCDate() - 1);
  inicio.max = ayer.toISOString().slice(0, 10);
  const estado = formulario.querySelector('[role="status"]');
  const boton = formulario.querySelector("button");
  const vigente = () => _currentDni === dni && card.isConnected;
  const leer = () => ({ inicio: inicio.value, motivo: formulario.elements.motivo.value.trim() });
  if (pendingFinancialIntents(slot).length) boton.textContent = "Revisar una corrección nueva";
  formulario.addEventListener("input", () => { estado.hidden = true; });
  formulario.addEventListener("submit", async evento => {
    evento.preventDefault();
    if (boton.disabled) return;
    const datos = leer();
    if (!datos.motivo) return;
    boton.disabled = true;
    estado.hidden = true;
    const enviar = (url, cuerpo) => authFetch(url, { method: "POST", body: JSON.stringify(cuerpo) });
    try {
      const respuesta = await enviar(`${ruta}/vista-previa`, datos);
      const vista = await respuesta.json().catch(() => null);
      if (!vigente() || JSON.stringify(leer()) !== JSON.stringify(datos)) return;
      if (!respuesta.ok || !vista?.token) throw new Error(vista?.message || "No se pudo calcular la corrección.");
      const impacto = document.createElement("p");
      impacto.className = "impacto-cobertura";
      impacto.textContent = [
        `${vista.plan || "Membresía"} · Pago #${vista.idPago}`,
        `Período actual: ${formatDate(vista.inicioAnterior)} a ${formatDate(vista.finAnterior)}`,
        `Período corregido: ${formatDate(vista.inicioNuevo)} a ${formatDate(vista.finNuevo)}`,
        `Conserva ${textoDias(vista.duracionDias)} · Cupo ${vista.cupo.ilimitado ? "ilimitado" : `${vista.cupo.semanal} por semana como base del cupo total`}`,
        `Asistencias pendientes que se podrán validar: ${vista.pendientesAtribuibles}`,
        `Cobro adicional: ${formatImporte(vista.cobroAdicional)}`,
        `Motivo: ${datos.motivo}`,
      ].join("\n");
      if (!await confirmarAccion({ titulo: "Corregir cobertura abonada", contenido: impacto,
        accion: "Confirmar corrección", accionId: "correccion" }) || !vigente()) return;
      const comando = { idSm: contrato.idSm, ...datos, token: vista.token };
      const key = createFinancialIntent(slot, comando);
      await confirmarCorreccionGuardada(dni, slot, { key, command: JSON.stringify(comando) });
    } catch (error) {
      if (vigente()) {
        estado.textContent = error.message || "No se pudo verificar la operación.";
        estado.dataset.estado = "advertencia";
        estado.hidden = false;
      }
    } finally {
      boton.disabled = false;
      boton.textContent = pendingFinancialIntents(slot).length
        ? "Revisar una corrección nueva" : "Revisar corrección";
    }
  });
  card.append(panel);
}

function slotCorreccion(dni) {
  return `correccion.${dni}.${getCurrentUser()?.username}`;
}

function mostrarCorreccionesPendientes(dni) {
  const panel = document.getElementById("correccionesPendientes");
  if (!panel || _currentDni !== dni || getCurrentUser()?.rol !== "ADMIN") return;
  const slot = slotCorreccion(dni);
  const pendientes = pendingFinancialIntents(slot);
  panel.hidden = pendientes.length === 0;
  panel.replaceChildren();
  if (!pendientes.length) return;
  const aviso = document.createElement("p");
  aviso.textContent = "Hay correcciones pendientes de verificar. Reintentá con la confirmación original. Para hacer otro cambio, prepará una corrección nueva desde la membresía.";
  panel.append(aviso);
  for (const entrada of pendientes) {
    const { idSm, inicio } = JSON.parse(entrada.command);
    const boton = document.createElement("button");
    boton.type = "button";
    boton.className = "btn-secondary mt-2";
    boton.dataset.accion = "reintentar-correccion";
    boton.textContent = `Reintentar membresía #${idSm} · ${formatDate(inicio)}`;
    boton.onclick = async () => {
      boton.disabled = true;
      await confirmarCorreccionGuardada(dni, slot, entrada);
    };
    panel.append(boton);
  }
}

async function confirmarCorreccionGuardada(dni, slot, entrada) {
  const { idSm, ...comando } = JSON.parse(entrada.command);
  const ruta = `${API_URL}/${encodeURIComponent(dni)}/membresias/${idSm}/correccion-cobertura`;
  let confirmada = false;
  try {
    const respuesta = await authFetch(ruta, { method: "POST", body: JSON.stringify(comando) });
    if (respuesta.status === 204) {
      completeFinancialIntent(slot, entrada.key);
      confirmada = true;
    } else if ([400, 404, 409, 422].includes(respuesta.status)) {
      const error = await respuesta.json().catch(() => null);
      completeFinancialIntent(slot, entrada.key);
      if (_currentDni === dni) Alerta.error(textoParaAlerta(error?.message || "La corrección fue rechazada."));
    } else {
      throw new Error("Resultado incierto");
    }
  } catch {
    if (_currentDni === dni) Alerta.warning("No se pudo verificar el resultado. Reintentá la misma corrección desde Membresías.");
  }
  if (_currentDni !== dni) return;
  mostrarCorreccionesPendientes(dni);
  if (confirmada) {
    Alerta.success("Cobertura corregida. Se conservó el pago original.");
    await actualizarCoberturaYPagos(dni);
  }
}

function explicarAdelanto(card, texto) {
  const nota = document.createElement("p");
  nota.className = "text-xs text-gray-400 py-1";
  nota.textContent = texto;
  card.append(nota);
}

async function habilitarReprogramacion(card, dni, idSm, futuras) {
  const ruta = `${API_URL}/${encodeURIComponent(dni)}/membresias/${idSm}/reprogramacion`;
  const abrir = document.createElement("button");
  abrir.type = "button";
  abrir.className = "btn-primary mt-2";
  abrir.dataset.accion = "reprogramar";
  abrir.textContent = "Adelantar membresía a hoy";
  const vigente = () => _currentDni === dni && card.isConnected;
  const mensaje = async (res) => (await res.json().catch(() => null))?.message
    ?? "No se pudo reprogramar la membresía.";
  const consultar = async () => {
    const res = await authFetch(`${ruta}/vista-previa`);
    if (!res.ok) throw new Error(await mensaje(res));
    return res.json();
  };
  try {
    await consultar();
  } catch (error) {
    // El servidor conoce restricciones adicionales (pago, fechas y cadena).
    if (vigente()) explicarAdelanto(card, error.message || "No se pudo consultar el adelanto.");
    return;
  }
  if (!vigente()) return;
  card.append(abrir);
  abrir.onclick = async () => {
    abrir.disabled = true;
    let seIntentoGuardar = false;
    try {
      const vista = await consultar();
      if (!vigente()) return;
      const contenido = document.createElement("div");
      const cobro = document.createElement("strong");
      cobro.textContent = `Cobro adicional: ${formatImporte(vista.cobroAdicional)}`;
      contenido.append(cobro);
      for (const [i, c] of vista.contratos.entries()) {
        const periodo = document.createElement("p");
        const plan = futuras.find(f => f.idSm === c.idSm)?.nombreMembresia || "Membresía";
        const cupo = c.cupo.ilimitado ? "ilimitado" : `${c.cupo.semanal} por semana como base del cupo total`;
        periodo.className = "impacto-cobertura";
        periodo.textContent = `${i === 0 ? "Se adelanta" : "Membresía posterior"} · ${plan}\n`
          + `Actual: ${formatDate(c.inicioAnterior)} a ${formatDate(c.finAnterior)}\n`
          + `Nuevo: ${formatDate(c.inicioNuevo)} a ${formatDate(c.finNuevo)}\n`
          + `Conserva ${textoDias(c.duracionDias)} · Cupo ${cupo} (${c.cupo.deCatalogo ? "plan asociado" : "condiciones acordadas"})`;
        contenido.append(periodo);
      }
      if (!await confirmarAccion({ titulo: "Adelantar membresía ya abonada", contenido,
        accion: "Confirmar adelanto", accionId: "reprogramacion" }) || !vigente()) return;
      seIntentoGuardar = true;
      const res = await authFetch(ruta, { method: "POST", body: JSON.stringify({ token: vista.token }) });
      if (!vigente()) return;
      if (res.ok) Alerta.success("Membresía adelantada sin cobro adicional.");
      else Alerta.error(textoParaAlerta(await mensaje(res)));
    } catch (error) {
      if (!vigente()) return;
      if (!seIntentoGuardar) {
        abrir.remove();
        explicarAdelanto(card, error.message || "No se pudo consultar el adelanto.");
      } else Alerta.error("No se pudo verificar el adelanto. Revisá los períodos resultantes.");
    } finally {
      abrir.disabled = false;
      if (seIntentoGuardar && vigente()) await actualizarCoberturaYPagos(dni);
    }
  };
}

async function cargarRutinaActiva(dni) {
  const container = document.getElementById("rutinaContainer");
  container.innerHTML = "";

  try {
    const res = await authFetch(`${API_URL}/${dni}/rutina-activa`);
    if (!res.ok || res.status === 204) {
      container.innerHTML = `
                <div class="flex flex-col items-center justify-center py-8 text-center">
                    <svg class="w-12 h-12 text-gray-600 mb-3" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                        <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M19 11H5m14 0a2 2 0 012 2v6a2 2 0 01-2 2H5a2 2 0 01-2-2v-6a2 2 0 012-2m14 0V9a2 2 0 00-2-2M5 11V9a2 2 0 012-2m0 0V5a2 2 0 012-2h6a2 2 0 012 2v2M7 7h10"/>
                    </svg>
                    <p class="text-gray-500">No hay rutina activa asignada</p>
                </div>
            `;
      return;
    }

    const rutina = await res.json();

    // Si solo retorna un mensaje, no hay rutina
    if (rutina.mensaje) {
      container.innerHTML = `
                <div class="flex flex-col items-center justify-center py-8 text-center">
                    <svg class="w-12 h-12 text-gray-600 mb-3" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                        <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M19 11H5m14 0a2 2 0 012 2v6a2 2 0 01-2 2H5a2 2 0 01-2-2v-6a2 2 0 012-2m14 0V9a2 2 0 00-2-2M5 11V9a2 2 0 012-2m0 0V5a2 2 0 012-2h6a2 2 0 012 2v2M7 7h10"/>
                    </svg>
                    <p class="text-gray-500">${rutina.mensaje}</p>
                </div>
            `;
      return;
    }

    container.innerHTML = `
            <div class="bg-indigo-500/10 border border-indigo-500/30 rounded-lg p-4 flex flex-col md:flex-row md:items-center md:justify-between gap-4">
                <div>
                    <h3 class="text-lg font-semibold text-[var(--beige)]">${rutina.nombre || "Sin nombre"}</h3>
                    <div class="flex flex-wrap gap-4 mt-2 text-sm text-gray-400">
                        <span class="flex items-center gap-1">
                            <svg class="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M16 7a4 4 0 11-8 0 4 4 0 018 0zM12 14a7 7 0 00-7 7h14a7 7 0 00-7-7z"/>
                            </svg>
                            ${rutina.nombreEmpleado || "Sin asignar"}
                        </span>
                        <span class="flex items-center gap-1">
                            <svg class="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M8 7V3m8 4V3m-9 8h10M5 21h14a2 2 0 002-2V7a2 2 0 00-2-2H5a2 2 0 00-2 2v12a2 2 0 002 2z"/>
                            </svg>
                            ${formatDate(rutina.fecha)}
                        </span>
                        ${rutina.descripcion ? `<span class="text-gray-500">${rutina.descripcion}</span>` : ""}
                    </div>
                </div>
                <button onclick="window.location.hash='#/ver-rutina?id=${rutina.idRutina}'" 
                    class="bg-indigo-500/20 hover:bg-indigo-500/30 text-indigo-200 hover:text-white border border-indigo-500/40 px-3 py-1.5 text-sm rounded-md transition">
                    Ver rutina completa
                </button>
            </div>
        `;
  } catch (err) {
    console.error("Error al cargar la rutina activa:", err);
    container.innerHTML = `
            <div class="flex flex-col items-center justify-center py-8 text-center">
                <p class="text-red-400">Error al cargar la rutina</p>
            </div>
        `;
  }
}

/* ===== DETALLES SOCIO Y MEMBRESÍA ===== */
async function cargarSocio(dni) {
  try {
    const res = await getSocioFetch(dni);

    if (!res.ok) {
      console.error("Error en respuesta:", res.status, res.statusText);
      Alerta.error("Error al cargar los datos del socio");
      return;
    }

    const socio = await res.json();
    if (_currentDni !== dni) return;

    // Actualizar Hero Section
    const nombreCompleto = socio.nombre || "Sin nombre";
    document.getElementById("nombreSocio").textContent = nombreCompleto;
    document.getElementById("dniSocio").textContent = socio.dni || "--------";

    // Avatar Dinámico (Color Hash)
    const iniciales = nombreCompleto
      .split(" ")
      .slice(0, 2)
      .map((n) => n.charAt(0).toUpperCase())
      .join("");

    const colors = [
      "bg-rose-500/10 text-rose-400 border-rose-500/20 shadow-[0_0_20px_rgba(244,63,94,0.15)]",
      "bg-blue-500/10 text-blue-400 border-blue-500/20 shadow-[0_0_20px_rgba(59,130,246,0.15)]",
      "bg-emerald-500/10 text-emerald-400 border-emerald-500/20 shadow-[0_0_20px_rgba(16,185,129,0.15)]",
      "bg-purple-500/10 text-purple-400 border-purple-500/20 shadow-[0_0_20px_rgba(168,85,247,0.15)]",
      "bg-orange-500/10 text-orange-400 border-orange-500/20 shadow-[0_0_20px_rgba(249,115,22,0.15)]",
      "bg-cyan-500/10 text-cyan-400 border-cyan-500/20 shadow-[0_0_20px_rgba(6,182,212,0.15)]",
    ];

    const glowColors = [
      "bg-rose-500",
      "bg-blue-500",
      "bg-emerald-500",
      "bg-purple-500",
      "bg-orange-500",
      "bg-cyan-500",
    ];

    let hash = 0;
    for (let i = 0; i < nombreCompleto.length; i++) {
      hash = nombreCompleto.charCodeAt(i) + ((hash << 5) - hash);
    }
    const colorIndex = Math.abs(hash) % colors.length;

    const avatarEl = document.getElementById("avatarSocio");
    avatarEl.className = `relative w-12 h-12 rounded-xl flex items-center justify-center text-lg font-bold border ${colors[colorIndex]}`;
    avatarEl.textContent = iniciales || "--";

    // Decorative glow
    document.getElementById("avatarDecoration").className =
      `absolute -inset-2 rounded-[2rem] opacity-20 blur-xl transition-all duration-500 ${glowColors[colorIndex]}`;

    // Teléfono
    const telEl = document.getElementById("telefonoSocio");
    if (telEl) {
      if (socio.telefono) {
        telEl.querySelector("span").textContent = socio.telefono;
        telEl.style.display = "flex";
      } else {
        telEl.style.display = "none";
      }
    }

    // Email
    const emailEl = document.getElementById("emailSocio");
    if (emailEl) {
      if (socio.email) {
        emailEl.querySelector("span").textContent = socio.email;
        emailEl.style.display = "flex";
      } else {
        emailEl.style.display = "none";
      }
    }
  } catch (err) {
    console.error("Error al cargar socio:", err);
    Alerta.error("Error al cargar los datos del socio");
  }
}

/* ===== HISTORIAL DE PAGOS ===== */
function getPagosSocio(dni) {
  cachePagos ??= authFetch(`${API_URL}/${dni}/pagos`)
    .then(res => res.ok ? res.json() : null)
    .catch(() => null);
  return cachePagos;
}

async function cargarHistorialPagos(dni) {
  const tbody = document.getElementById("tablaPagosBody");

  try {
    const pagos = await getPagosSocio(dni);
    if (!pagos) throw new Error("Error cargando pagos");

    if (!pagos || pagos.length === 0) {
      tbody.innerHTML = `
                <tr>
                    <td colspan="4">
                        <div class="empty-state py-8">
                            <div class="empty-state-icon">
                                <svg class="w-6 h-6" fill="none" stroke="currentColor" stroke-width="1.5" viewBox="0 0 24 24">
                                    <path stroke-linecap="round" stroke-linejoin="round" d="M2.25 18.75a60.07 60.07 0 0115.797 2.101c.727.198 1.453-.342 1.453-1.096V18.75M3.75 4.5v.75A.75.75 0 013 6h-.75m0 0v-.375c0-.621.504-1.125 1.125-1.125H20.25M2.25 6v9m18-10.5v.75c0 .414.336.75.75.75h.75m-1.5-1.5h.375c.621 0 1.125.504 1.125 1.125v9.75c0 .621-.504 1.125-1.125 1.125h-.375m1.5-1.5H21a.75.75 0 00-.75.75v.75m0 0H3.75m0 0h-.375a1.125 1.125 0 01-1.125-1.125V15m1.5 1.5v-.75A.75.75 0 003 15h-.75M15 10.5a3 3 0 11-6 0 3 3 0 016 0zm3 0h.008v.008H18V10.5zm-12 0h.008v.008H6V10.5z" />
                                </svg>
                            </div>
                            <h3 class="empty-state-title">Sin pagos</h3>
                            <p class="empty-state-desc">No hay pagos registrados para este socio</p>
                        </div>
                    </td>
                </tr>
            `;
      return;
    }

    const puedeAnular = getCurrentUser()?.rol === "ADMIN";
    tbody.innerHTML = pagos
      .map((pago) => {
        const fecha = formatDate(pago.fecha);
        const detalles = textoParaAlerta(pago.detalles?.map((d) => `${d.nombre} x${d.cantidad}`).join(", ") || "-");
        const monto = `$${pago.monto?.toLocaleString("es-AR") || 0}`;

        // Estado con colores semánticos
        let dotColor = "bg-emerald-500 shadow-[0_0_8px_rgba(16,185,129,0.5)]";
        if (pago.estado === "ANULADO" || pago.estado === "ELIMINADO")
          dotColor = "bg-red-500 shadow-[0_0_8px_rgba(239,68,68,0.5)]";
        else if (pago.estado === "PENDIENTE")
          dotColor = "bg-yellow-500 shadow-[0_0_8px_rgba(234,179,8,0.5)]";

        const btnAnular =
          puedeAnular && pago.estado === "PAGADO"
            ? `<button data-id="${pago.idPago}" data-monto="${pago.monto}" class="btn-anular w-8 h-8 flex items-center justify-center rounded-lg text-gray-500 hover:text-red-400 hover:bg-red-500/10 transition-colors" aria-label="Anular pago #${pago.idPago}" title="Anular pago">
                    <svg class="w-4 h-4" fill="none" stroke="currentColor" stroke-width="2" viewBox="0 0 24 24">
                        <path stroke-linecap="round" stroke-linejoin="round" d="M6 18L18 6M6 6l12 12" />
                    </svg>
                   </button>`
            : '<span class="text-gray-600 text-xs w-8 inline-block text-center">—</span>';

        return `
                <tr class="hover:bg-[#161616] transition-colors group">
                    <td class="py-3 px-4">
                        <div class="flex items-center gap-2">
                            <span class="w-1.5 h-1.5 rounded-full ${dotColor}"></span>
                            <span class="text-sm text-gray-400 font-medium group-hover:text-gray-300 transition-colors">${fecha}</span>
                        </div>
                        <span class="text-xs text-gray-500">${textoParaAlerta(pago.estado ?? "Sin estado")}</span>
                        ${pago.registradoEn ? `<span class="block text-xs text-gray-400" title="Registro en Argentina">Cargado ${formatoRegistroCobro.format(new Date(pago.registradoEn))}</span>` : ""}
                    </td>
                    <td class="py-3 px-4 max-w-[120px] truncate text-sm text-gray-300 font-medium" title="${detalles}">${detalles}</td>
                    <td class="py-3 px-4 text-right">
                        <span class="text-sm font-bold text-gray-200">${monto}</span>
                    </td>
                    <td class="py-3 px-4 text-center">
                        <div class="flex items-center justify-center">
                            ${btnAnular}
                        </div>
                    </td>
                </tr>
            `;
      })
      .join("");

    // Agregar event listeners a los botones de anular
    tbody.querySelectorAll(".btn-anular").forEach((btn) => {
      btn.addEventListener("click", () => {
        const idPago = btn.dataset.id;
        const monto = btn.dataset.monto;
        abrirModalAnular(idPago, monto, pagos.find(pago => String(pago.idPago) === idPago)?.detalles);
      });
    });
  } catch (err) {
    console.error("Error cargando pagos:", err);
    tbody.innerHTML = `
            <tr>
                <td colspan="4">
                    <div class="empty-state py-8">
                        <p class="text-red-400 text-sm">Error al cargar los pagos</p>
                    </div>
                </td>
            </tr>
        `;
  }
}

function abrirModalAnular(idPago, monto, detalles) {
  pagoAAnular = idPago;
  const modal = document.getElementById("modalAnularPago");
  const info = document.getElementById("modalPagoInfo");

  info.textContent = `Pago #${idPago} - Monto: $${Number(monto).toLocaleString("es-AR")}`;
  document.getElementById("modalEfectosPago").textContent = textoReversion(detalles);
  document.getElementById("modalConflictoPago").hidden = true;
  document.getElementById("btnConfirmarAnular").disabled = false;
  modal.classList.remove("hidden");
  document.getElementById("btnCancelarAnular").focus();
}

function cerrarModalAnular() {
  pagoAAnular = null;
  document.getElementById("modalAnularPago").classList.add("hidden");
}

async function confirmarAnularPago(dni) {
  if (!pagoAAnular) return;

  const btn = document.getElementById("btnConfirmarAnular");
  if (btn.disabled) return;
  const cancelar = document.getElementById("btnCancelarAnular");
  const textoOriginal = btn.textContent;
  let bloqueado = false;

  try {
    btn.disabled = true;
    cancelar.disabled = true;
    btn.textContent = "Anulando...";

    const res = await authFetch(`/pagos/${pagoAAnular}/anular`, {
      method: "PATCH",
    });

    if (!res.ok) {
      const error = await res.json().catch(() => ({}));
      const conflicto = document.getElementById("modalConflictoPago");
      conflicto.textContent = mensajeReversion(error, "No se pudo anular el pago.");
      conflicto.hidden = false;
      bloqueado = res.status === 409;
      return;
    }

    Alerta.success("Pago anulado correctamente");
    cerrarModalAnular();

    await actualizarCoberturaYPagos(dni);
  } catch (err) {
    console.error("Error anulando pago:", err);
    Alerta.error("No se pudo confirmar la anulación. Revisá el historial del pago.");
  } finally {
    btn.disabled = bloqueado;
    cancelar.disabled = false;
    btn.textContent = textoOriginal;
  }
}
