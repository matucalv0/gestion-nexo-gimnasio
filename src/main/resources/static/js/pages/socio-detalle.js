import { checkAuth, getCurrentUser } from "../auth/auth.js";
import { authFetch } from "../api/api.js";
import { Alerta } from "../ui/alerta.js";
import { formatDate, formatDateTime } from "../utils/date-utils.js";
import { navigateTo, getRouteParams } from "../utils/navigate.js";
import { ajustarFechaPersonalizada, mensajeReversion, modalidadPredeterminada, recuperarPagosPendientes, registrarPagoConCobertura, textoParaAlerta, textoReversion } from "../utils/pago-cobertura.js";

checkAuth();
const API_URL = "/socios";

// Estado global
let membresiaActual = null;
let membresiasDisponibles = [];
let pagoAAnular = null;

let cacheSocioFetch = null;
let cacheDni = null;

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
}

let _currentDni = null;

export async function init() {
  const params = getRouteParams();
  const dni = params.get("dni");
  _currentDni = dni;

  if (!dni) {
    Alerta.error("Socio inválido");
    return;
  }
  invalidarCaches();
  await recuperarPagosPendientes(`renovacion.${dni}`, authFetch, Alerta, document.getElementById("impactoRenovacion"));
  if (_currentDni !== dni) return;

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
    ?.addEventListener("click", () => renovarMembresia(dni));
  document.getElementById("modalidadRenovacion")?.addEventListener("change", () => {
    document.getElementById("impactoRenovacion").hidden = true;
    sincronizarFechaRenovacion();
  });
  document.getElementById("fechaRenovacion")?.addEventListener("change", () => {
    document.getElementById("impactoRenovacion").hidden = true;
  });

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
}

async function cargarMembresiasDisponibles() {
  try {
    const res = await authFetch("/membresias");
    membresiasDisponibles = await res.json();
  } catch (err) {
    console.error("Error cargando membresías:", err);
  }
}

async function renovarMembresia(dni) {
  if (!membresiaActual) {
    Alerta.error("No se pudo obtener la membresía actual");
    return;
  }

  const btn = document.getElementById("btnRenovarMembresia");
  if (btn.disabled) return;
  const texto = btn.querySelector("#btnRenovarTexto");
  const textoOriginal = texto.textContent;
  const modalidadInicio = document.getElementById("modalidadRenovacion").value;
  const fechaInicioMembresia = modalidadInicio === "PERSONALIZADA" ? document.getElementById("fechaRenovacion").value : null;
  if (modalidadInicio === "PERSONALIZADA" && !fechaInicioMembresia) {
    return Alerta.warning("Seleccioná una fecha de inicio personalizada.");
  }
  const membresia = membresiaActual;

  try {
    btn.disabled = true;
    texto.textContent = "Procesando...";

    // Obtener primer empleado activo
    const resEmpleados = await authFetch("/empleados");
    const empleados = await resEmpleados.json();
    const empleadoActivo = empleados.find((e) => e.activo);
    if (!empleadoActivo) {
      Alerta.error("No hay empleados activos para registrar el pago");
      return;
    }

    // Obtener primer medio de pago
    const resMedios = await authFetch("/mediosdepago");
    const mediosPago = await resMedios.json();
    if (mediosPago.length === 0) {
      Alerta.error("No hay medios de pago configurados");
      return;
    }

    // Crear el pago
    const pagoData = {
      estado: "PAGADO",
      dniSocio: dni,
      idMedioPago: mediosPago[0].idMedioPago,
      dniEmpleado: empleadoActivo.dni,
      modalidadInicio,
      fechaInicioMembresia,
      detalles: [
        {
          idMembresia: membresia.idMembresia,
          cantidad: 1,
          precioUnitario: membresia.precioSugerido,
        },
      ],
    };

    const resultado = await registrarPagoConCobertura({
      slot: `renovacion.${dni}`, comando: pagoData, transport: authFetch, alertas: Alerta,
      panel: document.getElementById("impactoRenovacion"),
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
    if (texto.textContent === "Procesando...") texto.textContent = textoOriginal;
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

    // Actualizar KPI Estado
    const kpiEstadoCard = document.getElementById("kpiEstado");
    const estadoEl = kpiEstadoCard.querySelector("p:last-child");
    estadoEl.textContent = activo ? "Vigente" : "Sin cobertura";
    estadoEl.className = `kpi-value ${activo ? "text-green-400" : "text-red-400"}`;

    // Actualizar Status Badge en Hero
    const statusBadge = document.getElementById("statusBadge");
    const statusText = document.getElementById("statusText");
    if (activo) {
      statusBadge.className = "status-badge status-badge-success";
    } else {
      statusBadge.className = "status-badge status-badge-danger";
    }
    statusText.textContent = activo ? "COBERTURA VIGENTE" : "SIN COBERTURA ACTUAL";

    document.getElementById("kpiMembresia").querySelector("p:last-child").textContent =
      socio.nombreMembresia ?? "Sin plan vigente";
    document.getElementById("diasCoberturaContinua").textContent = textoDias(socio.diasCoberturaContinua);
    document.getElementById("finCoberturaContinua").textContent =
      socio.finCoberturaContinua ? `Hasta el ${formatDate(socio.finCoberturaContinua)}` : "";
    document.getElementById("expiryDate").textContent = formatDate(socio.fechaVencimientoMembresia);
    document.getElementById("expiryDays").textContent = textoDias(socio.diasRestantes);
    document.getElementById("expiryInfo").classList.remove("hidden");
    const disponible = document.getElementById("cupoDisponible");
    disponible.textContent = activo ? "Consultando…" : "Sin cobertura actual";
    if (activo) {
      const cupo = await authFetch(`${API_URL}/${dni}/asistencias-disponibles`);
      if (cupo.ok) {
        const { disponibles } = await cupo.json();
        disponible.textContent = disponibles === 2147483647 ? "Ilimitadas" : String(disponibles);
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
  membresiaActual = null;
  try {
    const [resSocio, resContratos] = await Promise.all([getSocioFetch(dni), authFetch(`${API_URL}/${dni}/membresias`)]);
    if (!resSocio.ok || !resContratos.ok) throw new Error("No se pudieron consultar los contratos");
    const [socio, contratos] = await Promise.all([resSocio.json(), resContratos.json()]);
    if (_currentDni !== dni) return;
    const proxima = socio.contratacionesFuturas?.[0];
    document.getElementById("proximaCobertura").textContent = proxima
      ? `Próxima contratación: ${proxima.nombreMembresia ?? "Plan"} desde el ${formatDate(proxima.fechaInicio)}`
      : "Sin próximas contrataciones.";

    const vigentes = contratos.filter(c => c.estadoCobertura === "VIGENTE");
    const futuras = contratos.filter(c => c.estadoCobertura === "FUTURA");
    const historicas = contratos.filter(c => !vigentes.includes(c) && !futuras.includes(c)).reverse();
    container.replaceChildren();
    for (const contrato of [...vigentes, ...futuras, ...historicas]) {
      const card = renderMembresiaCard(container, contrato);
      if (!vigentes.length && contrato === futuras[0] && getCurrentUser()?.rol === "ADMIN") {
        void habilitarReprogramacion(card, dni, contrato.idSm);
      }
    }
    if (!contratos.length) container.textContent = "Sin contrataciones registradas.";

    const plan = vigentes.find(c => c.nombreMembresia === socio.nombreMembresia)
      ?? vigentes[0] ?? proxima ?? historicas.find(c => c.estadoCobertura === "VENCIDA");
    membresiaActual = membresiasDisponibles.find(m => m.idMembresia === plan?.idMembresia && m.activo !== false) ?? null;
    if (membresiaActual) {
      btnRenovar.classList.remove("hidden");
      opciones.hidden = false;
      btnRenovar.querySelector("#btnRenovarTexto").textContent =
        `Renovar ${membresiaActual.nombre} - $${membresiaActual.precioSugerido}`;
      document.getElementById("modalidadRenovacion").value = modalidadPredeterminada(socio);
      document.getElementById("fechaRenovacion").value = "";
      sincronizarFechaRenovacion();
    }
  } catch (err) {
    console.error("Error al consultar contratos:", err);
    container.textContent = "No se pudieron cargar las contrataciones.";
  }
}

function renderMembresiaCard(container, contrato) {
  const estados = { VIGENTE: "Vigente", FUTURA: "Programada", VENCIDA: "Vencida", DESACTIVADA: "Desactivada" };
  const congelado = contrato.duracionContratada != null;
  const card = document.createElement("article");
  card.className = "bg-[#111] border border-[#222] rounded-xl p-4 text-sm space-y-1";
  card.dataset.contrato = contrato.idSm;
  const titulo = document.createElement("h3");
  titulo.className = "font-bold text-gray-100";
  titulo.textContent = `${contrato.nombreMembresia || "Plan"} · ${estados[contrato.estadoCobertura] || "Estado sin informar"}`;
  card.append(titulo);
  const campos = [
    `Fechas efectivas: ${formatDate(contrato.fechaInicio)} a ${contrato.fechaHasta ? formatDate(contrato.fechaHasta) : "sin fin definido"}`,
    contrato.precio != null ? `Precio del contrato: $${Number(contrato.precio).toLocaleString("es-AR")}` : "",
  ];
  if (congelado) {
    campos.push(`Contratado: ${formatDate(contrato.inicioContratado)} a ${formatDate(contrato.finContratado)} (${textoDias(contrato.duracionContratada)})`);
    campos.push(`Tipo: ${contrato.tipoContratado ?? "Sin informar"} · Cupo: ${contrato.cupoSemanalContratado ? `${contrato.cupoSemanalContratado} por semana (base del cupo total)` : "ilimitado"}`);
  } else {
    campos.push("Fechas originales y condiciones del plan no registradas.");
  }
  for (const texto of campos.filter(Boolean)) {
    const linea = document.createElement("p");
    linea.className = "text-gray-400";
    linea.textContent = texto;
    card.append(linea);
  }
  container.append(card);
  return card;
}

async function habilitarReprogramacion(card, dni, idSm) {
  const ruta = `${API_URL}/${encodeURIComponent(dni)}/membresias/${idSm}/reprogramacion`;
  const panel = document.createElement("p");
  panel.className = "whitespace-pre-line rounded-lg border border-amber-500/30 p-3 text-sm text-amber-300";
  panel.setAttribute("role", "status");
  const abrir = document.createElement("button");
  abrir.type = "button";
  abrir.className = "btn-secondary";
  abrir.dataset.accion = "reprogramar";
  abrir.textContent = "Reprogramar";
  const confirmar = abrir.cloneNode();
  confirmar.dataset.accion = "confirmar-reprogramacion";
  confirmar.textContent = "Confirmar reprogramación";
  const cancelar = abrir.cloneNode();
  cancelar.dataset.accion = "cancelar-reprogramacion";
  cancelar.textContent = "Cancelar";
  const vigente = () => _currentDni === dni && card.isConnected;
  const mensaje = async (res) => (await res.json().catch(() => null))?.message
    ?? "No se pudo reprogramar la membresía.";

  try {
    const res = await authFetch(`${ruta}/vista-previa`);
    if (!vigente()) return;
    if (!res.ok) {
      panel.textContent = await mensaje(res);
      card.append(panel);
      return;
    }
    const vista = await res.json();
    card.append(abrir);
    abrir.onclick = () => {
      abrir.remove();
      panel.textContent = [
        `Adelantar membresía ya abonada · Cobro adicional: $${vista.cobroAdicional}`,
        ...vista.contratos.map(c => {
          const cupo = c.cupo.ilimitado ? "ilimitado" : `${c.cupo.semanal} por semana`;
          const origen = c.cupo.deCatalogo ? "plan asociado" : "contratado";
          return `Contrato #${c.idSm} (${textoDias(c.duracionDias)}): `
            + `${formatDate(c.inicioAnterior)} a ${formatDate(c.finAnterior)} → `
            + `${formatDate(c.inicioNuevo)} a ${formatDate(c.finNuevo)}. Cupo: ${cupo} (${origen})`;
        }),
      ].join("\n");
      card.append(panel, confirmar, cancelar);
    };
    cancelar.onclick = () => {
      panel.remove();
      confirmar.remove();
      cancelar.remove();
      card.append(abrir);
    };
    confirmar.onclick = async () => {
      confirmar.disabled = cancelar.disabled = true;
      try {
        const res = await authFetch(ruta, { method: "POST", body: JSON.stringify({ token: vista.token }) });
        if (!vigente()) return;
        if (res.ok) Alerta.success("Membresía reprogramada sin cobro adicional.");
        else Alerta.error(await mensaje(res));
      } catch {
        if (vigente()) Alerta.error("No se pudo verificar el resultado de la reprogramación.");
      } finally {
        if (vigente()) {
          confirmar.remove();
          cancelar.remove();
          await actualizarCoberturaYPagos(dni);
        }
      }
    };
  } catch {
    if (vigente()) Alerta.error("No se pudo consultar la reprogramación de la membresía.");
  }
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
    avatarEl.className = `relative w-24 h-24 rounded-2xl flex items-center justify-center text-3xl font-black border-2 transition-all duration-300 ${colors[colorIndex]}`;
    avatarEl.innerHTML = `<span>${iniciales || "--"}</span>`;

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
async function cargarHistorialPagos(dni) {
  const tbody = document.getElementById("tablaPagosBody");

  try {
    const res = await authFetch(`${API_URL}/${dni}/pagos`);
    if (!res.ok) throw new Error("Error cargando pagos");

    const pagos = await res.json();

    if (!pagos || pagos.length === 0) {
      tbody.innerHTML = `
                <tr>
                    <td colspan="5">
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

        // Solo mostrar botón anular si está PAGADO
        const btnAnular =
          pago.estado === "PAGADO"
            ? `<button data-id="${pago.idPago}" data-monto="${pago.monto}" class="btn-anular w-8 h-8 flex items-center justify-center rounded-lg text-gray-500 hover:text-red-400 hover:bg-red-500/10 transition-colors" title="Anular Pago">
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
                <td colspan="5">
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
