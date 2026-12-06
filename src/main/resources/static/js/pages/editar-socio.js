import { checkAuth } from "../auth/auth.js";
import { authFetch } from "../api/api.js";
import { Alerta } from "../ui/alerta.js";
import { navigateTo, getRouteParams } from "../utils/navigate.js";

checkAuth();

const API_URL = "/socios";

export async function init() {
  const form = document.getElementById("editarSocioForm");
  const btnVolver = document.getElementById("btnVolver");


  const params = getRouteParams();
  const dni = params.get("dni");

  if (btnVolver) {
    btnVolver.addEventListener("click", () => history.back());
  }

  if (!dni) {
    Alerta.error("Socio inválido");
    return;
  }

  await cargarSocio(dni, form);

  form.addEventListener("submit", (e) => editarSocio(e, dni, form));
}

export function destroy() { }

/* ===== cargar ===== */
async function cargarSocio(dni, form) {
  try {
    const res = await authFetch(`${API_URL}/${dni}`);
    if (!res.ok) throw new Error();
    const socio = await res.json();
    if (socio.identidadCobertura == null || socio.version == null) throw new Error();

    form.nuevoDni.value = socio.dni ?? "";
    form.nombre.value = socio.nombre ?? "";
    form.fechaNacimiento.value = socio.fechaNacimiento ?? "";
    form.telefono.value = socio.telefono ?? "";
    form.email.value = socio.email ?? "";
    form.dataset.version = socio.version;
    form.dataset.identidadCobertura = socio.identidadCobertura;

  } catch {
    Alerta.error("Error al cargar socio");
  }
}

/* ===== patch ===== */
async function editarSocio(e, dni, form) {
  e.preventDefault();
  if (form.dataset.version == null || !form.dataset.identidadCobertura) {
    return Alerta.warning("Volvé a cargar el socio antes de editarlo");
  }
  limpiarErrores();

  const data = {
    nuevoDni: form.nuevoDni.value.trim(),
    nombre: form.nombre.value.trim(),
    fechaNacimiento: form.fechaNacimiento.value.trim(),
    telefono: form.telefono.value.trim(),
    email: form.email.value.trim(),
    version: Number(form.dataset.version),
    identidadCobertura: form.dataset.identidadCobertura
  };

  try {
    const res = await authFetch(`${API_URL}/${dni}`, {
      method: "PATCH",
      body: JSON.stringify(data)
    });

    const body = await res.json();

    if (!res.ok) {
      manejarErrores(res, body, form);
      return;
    }

    form.dataset.version = body.version;
    Alerta.success("Socio actualizado correctamente");

    if (data.nuevoDni && data.nuevoDni !== dni) {
      setTimeout(() => {
        navigateTo('editar-socio', { dni: data.nuevoDni });
      }, 1500);
    }

  } catch {
    Alerta.error("No se pudo conectar con el servidor");
  }
}

/* ===== helpers ===== */
function limpiarErrores() {
  document.querySelectorAll(".error").forEach(e => e.textContent = "");
}

function manejarErrores(res, body, form) {
  if (res.status === 400 && body?.errors) {
    Object.entries(body.errors).forEach(([campo, mensaje]) => {
      const input = form.querySelector(`[name="${campo}"]`);
      if (!input) return;
      input.nextElementSibling.textContent = mensaje;
    });
    return;
  }

  const mensaje = body.message || "Error al editar socio";
  if (res.status >= 500) Alerta.error(mensaje);
  else Alerta.warning(mensaje);
}

