import { checkAuth } from "../auth/auth.js";
import { authFetch } from "../api/api.js";
import { Alerta } from "../ui/alerta.js";
import { renderPagination } from "../ui/pagination.js";
import { renderMasterTable, createAvatarCell } from "../ui/tabla.js";
import { fechaComercialISO, formatDate } from "../utils/date-utils.js";
import { navigateTo, getRouteParams } from "../utils/navigate.js";

checkAuth();

const API_URL = "/asistencias";

// Estado paginación
let currentPage = 0;
let solicitudTabla = 0;
const pageSize = 20;

export function init() {
  const tablaBody = document.getElementById("tablaAsistenciasBody");

  // Filtros
  const inputBusqueda = document.getElementById("inputBusqueda");
  const inputDesde = document.getElementById("filtroDesde");
  const inputHasta = document.getElementById("filtroHasta");
  const btnBuscar = document.getElementById("btnBuscar");
  const btnLimpiar = document.getElementById("btnLimpiarFiltros");

  // Filtro Mes (solo gráfico)
  // Leer parámetros URL (para redirección desde dashboard y asistencias)
  const params = getRouteParams();
  const initDate = params.get("date");
  const inputMes = document.getElementById("filtroMesAsistencias");

  // Inicializar fechas (últimos 30 días)
  const hoy = fechaComercialISO();
  const hace30dias = new Date(`${hoy}T12:00:00Z`);
  hace30dias.setUTCDate(hace30dias.getUTCDate() - 30);

  if (inputHasta) inputHasta.value = initDate || hoy;
  if (inputDesde) inputDesde.value = initDate || hace30dias.toISOString().split("T")[0];
  currentPage = 0;

  document
    .getElementById("btnHome")
    ?.addEventListener("click", () => history.back());

  // Botón Buscar / Filtrar
  btnBuscar?.addEventListener("click", () => {
    currentPage = 0;
    cargarAsistencias(tablaBody);
  });

  // Enter en buscador
  inputBusqueda?.addEventListener("keypress", (e) => {
    if (e.key === "Enter") {
      currentPage = 0;
      cargarAsistencias(tablaBody);
    }
  });

  // Botón Limpiar
  btnLimpiar?.addEventListener("click", () => {
    if (inputBusqueda) inputBusqueda.value = "";
    if (inputDesde) inputDesde.value = "";
    if (inputHasta) inputHasta.value = "";
    currentPage = 0;
    cargarAsistencias(tablaBody);
  });

  // set mes actual por defecto para el gráfico
  if (inputMes) inputMes.value = mesActualISO();

  // listener: el mes impacta SOLO en el gráfico
  inputMes?.addEventListener("change", () => {
    cargarGrafico();
  });

  // carga inicial
  cargarAsistencias(tablaBody);
  cargarKPIs();
  cargarGrafico();
}

export function destroy() {
  if (chart) chart.destroy();
}

/* ================== ASISTENCIAS (TABLA) ================== */

async function cargarAsistencias(tablaBody) {
  const solicitud = ++solicitudTabla;
  try {
    if (!tablaBody) return;

    const q = document.getElementById("inputBusqueda")?.value || "";
    const desde = document.getElementById("filtroDesde")?.value || "";
    const hasta = document.getElementById("filtroHasta")?.value || "";

    let url = `${API_URL}?page=${currentPage}&size=${pageSize}`;
    if (q) url += `&q=${encodeURIComponent(q)}`;
    if (desde) url += `&desde=${desde}`;
    if (hasta) url += `&hasta=${hasta}`;

    const res = await authFetch(url);
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    const pageData = await res.json();
    if (solicitud !== solicitudTabla || !tablaBody.isConnected) return;

    // pageData es PageResponseDTO
    renderAsistenciasTable(tablaBody, pageData.content);

    renderPagination(
      document.getElementById("paginationContainer"),
      pageData.page,
      pageData.totalPages,
      (newPage) => {
        currentPage = newPage;
        cargarAsistencias(tablaBody);
      },
    );
  } catch (err) {
    if (solicitud !== solicitudTabla || !tablaBody?.isConnected) return;
    console.error(err);
    Alerta.error("Error al cargar asistencias");
  }
}

function renderAsistenciasTable(tablaBody, asistencias) {
  const emptyState = document.getElementById("emptyStateAsistencias");

  renderMasterTable({
    tbody: tablaBody,
    emptyElement: emptyState,
    data: asistencias,
    columns: [
      {
        render: (a) => createAvatarCell(a.nombre)
      },
      {
        field: "dni",
        className: "text-left font-mono text-xs text-gray-400"
      },
      {
        field: "fechaHora",
        className: "text-left font-mono text-xs text-gray-300 tabular-nums whitespace-nowrap",
        format: valor => formatDate(valor?.slice(0, 10))
      },
      {
        field: "fechaHora",
        className: "text-left font-mono text-xs text-gray-300 tabular-nums",
        format: valor => /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}/.test(valor) ? valor.slice(11, 16) : "—"
      },
      {
        field: "estado",
        format: estado => ({ VALIDA: "Válida", PENDIENTE: "Pendiente" })[estado] ?? "—"
      }
    ]
  });
}

/* ================== KPIs ================== */

async function cargarKPIs() {
  const mesInput = document.getElementById("filtroMesAsistencias");
  if (!mesInput) return;
  const mes = mesInput.value;
  if (!mes) return;

  try {
    const res = await authFetch(`${API_URL}/estadisticas/mes`);
    const stats = await res.json();

    document.getElementById("kpiTotalAsistencias").textContent =
      stats.totalAsistencias ?? 0;
    renderVariacion("varTotalAsistencias", stats.variacionAsistencias);

    document.getElementById("kpiPromedio").textContent =
      stats.promedioAsistencias ?? 0;
    renderVariacion("varPromedio", stats.variacionPromedio);

    document.getElementById("kpiSociosActivosTotal").textContent =
      stats.sociosActivos ?? 0;
    renderVariacion("varSociosActivos", stats.variacionSocios);

    const ul = document.getElementById("kpiSociosActivos");
    ul.innerHTML = "";

    if (!stats.sociosMasActivos || stats.sociosMasActivos.length === 0) {
      ul.innerHTML = `<li class="text-gray-500 text-sm">Sin datos para este mes</li>`;
      return;
    }

    stats.sociosMasActivos.forEach((s) => {
      const li = document.createElement("li");
      li.className =
        "flex items-center gap-3 p-3 rounded-lg border border-[#222] bg-[#111] hover:border-[#333] transition-colors";

      // Avatar dummy basado en inicial
      const initial = s.nombre ? s.nombre.charAt(0).toUpperCase() : "?";
      const hue =
        Array.from(s.nombre || "X").reduce(
          (acc, char) => acc + char.charCodeAt(0),
          0,
        ) % 360;

      li.innerHTML = `
        <div class="w-10 h-10 rounded bg-[#1a1a1a] flex flex-shrink-0 items-center justify-center font-bold text-white border border-[#333] relative overflow-hidden">
           <div class="absolute inset-x-0 bottom-0 h-1/2 opacity-20" style="background-color: hsl(${hue}, 70%, 50%)"></div>
           <span class="z-10">${initial}</span>
        </div>
        <div class="flex flex-col min-w-0 flex-1">
          <p class="text-sm font-medium text-white truncate">${s.nombre}</p>
          <p class="text-xs text-gray-500 font-mono mt-0.5 truncate">DNI: ${s.dni}</p>
        </div>
      `;
      ul.appendChild(li);
    });

    // Cargar hora pico
    await cargarHoraPico();
  } catch (err) {
    console.error(err);
    Alerta.error("Error al cargar KPIs");
  }
}

async function cargarHoraPico() {
  try {
    const res = await authFetch(`${API_URL}/estadisticas/hora-pico`);
    const data = await res.json();

    document.getElementById("kpiHoraPico").textContent =
      data.rangoHorario || "--:--";
    document.getElementById("kpiHoraPicoAsistencias").textContent =
      `${data.totalAsistencias || 0} asistencias`;
  } catch (err) {
    console.error("Error cargando hora pico", err);
  }
}

/* ================== GRÁFICO ================== */

let chart;

async function cargarGrafico() {
  const mesInput = document.getElementById("filtroMesAsistencias");
  if (!mesInput) return;
  const mes = mesInput.value;
  if (!mes) return;

  try {
    const res = await authFetch(`${API_URL}/estadisticas?mes=${mes}`);
    const data = await res.json();

    if (!data || data.length === 0) return;

    // 👉 Construir fechas locales correctas para evitar desfase
    const fechas = data.map((d) => {
      const [year, month, day] = d.fecha.split("-").map(Number);
      return new Date(year, month - 1, day); // hora local
    });

    const labels = fechas.map((d) => d.getDate()); // solo día para el eje x
    const values = data.map((d) => d.totalAsistencias);

    const canvas = document.getElementById("AsistenciasDiaChart");
    if (!canvas) return;
    const ctx = canvas.getContext("2d");

    if (chart) chart.destroy();

    // Crear gradiente refinado para el fill
    const gradient = ctx.createLinearGradient(0, 0, 0, 240);
    gradient.addColorStop(0, "rgba(255, 107, 44, 0.25)");
    gradient.addColorStop(0.7, "rgba(255, 107, 44, 0.03)");
    gradient.addColorStop(1, "rgba(255, 107, 44, 0.0)");

    chart = new Chart(ctx, {
      type: "line",
      data: {
        labels,
        datasets: [
          {
            label: "Asistencias",
            data: values,
            borderColor: "#ff6b2c",
            backgroundColor: gradient,
            fill: true,
            tension: 0.28,
            borderWidth: 2.5,
            pointRadius: 2.5,
            pointHoverRadius: 6,
            pointBackgroundColor: "#0d0d11",
            pointHoverBackgroundColor: "#ff6b2c",
            pointBorderColor: "#ff6b2c",
            pointHoverBorderColor: "#ffffff",
            pointBorderWidth: 2,
            pointHoverBorderWidth: 2,
          },
        ],
      },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        interaction: {
          mode: "index",
          intersect: false,
        },
        animation: {
          duration: 600,
          easing: "easeOutQuart",
        },
        plugins: {
          legend: { display: false },
          tooltip: {
            backgroundColor: "rgba(13, 13, 17, 0.95)",
            borderColor: "rgba(255, 255, 255, 0.12)",
            borderWidth: 1,
            titleColor: "#ffffff",
            bodyColor: "#ff6b2c",
            titleFont: {
              size: 12,
              family: "'Plus Jakarta Sans', sans-serif",
              weight: "bold",
            },
            bodyFont: {
              size: 13,
              family: "'JetBrains Mono', monospace",
              weight: "bold",
            },
            padding: 12,
            cornerRadius: 10,
            displayColors: false,
            callbacks: {
              title: (items) => {
                const i = items[0].dataIndex;
                return new Intl.DateTimeFormat("es-AR", {
                  weekday: "long",
                  day: "numeric",
                  month: "long",
                }).format(fechas[i]);
              },
              label: (item) => `  ${item.parsed.y} asistencias`,
            },
          },
        },
        scales: {
          y: {
            beginAtZero: true,
            ticks: {
              color: "#71717a",
              font: { size: 10, family: "'JetBrains Mono', monospace" },
              padding: 8,
              maxTicksLimit: 6,
            },
            grid: {
              color: "rgba(255, 255, 255, 0.04)",
              borderDash: [4, 4],
              drawBorder: false,
            },
            border: { display: false },
          },
          x: {
            ticks: {
              color: "#71717a",
              font: { size: 11, family: "'Plus Jakarta Sans', sans-serif" },
              padding: 8,
              maxRotation: 0,
              callback: (value, index) => {
                const day = labels[index];
                return day === 1 ||
                  day % 7 === 0 ||
                  day === labels[labels.length - 1]
                  ? day
                  : "";
              },
            },
            grid: {
              display: false,
            },
            border: { display: false },
          },
        },
      },
    });
  } catch (err) {
    console.error(err);
    Alerta.error("Error al cargar gráfico");
  }
}

/* ================== UTIL ================== */

function mesActualISO() {
  return fechaComercialISO().slice(0, 7);
}

function renderVariacion(elementId, variacion) {
  const el = document.getElementById(elementId);
  if (!el || variacion == null) return;

  const esPositivo = variacion >= 0;
  const color = esPositivo ? "text-green-500" : "text-red-500";
  const icono = esPositivo ? "▲" : "▼";

  el.className = `text-xs font-bold ${color} ml-2`;
  el.innerHTML = `${icono} ${Math.abs(variacion).toFixed(1)}%`;
}
