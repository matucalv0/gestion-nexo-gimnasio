import { checkAuth, logout } from "../auth/auth.js";
import { authFetch } from "../api/api.js";
import { Alerta } from "../ui/alerta.js";
import { navigateTo, getRouteParams } from "../utils/navigate.js";
import { beginFinancialIntent, completeFinancialIntent, offerPendingFinancialIntents } from "../utils/financial-intent.js";

checkAuth();

export async function init() {

    await offerPendingFinancialIntents("gasto", "/gastos", authFetch, Alerta);
    await cargarMediosPago();

    document.getElementById("btnHome")?.addEventListener("click", () => history.back());
    document.getElementById("btnLogout")?.addEventListener("click", logout);

    gastoForm.addEventListener("submit", registrarGasto);
}

export function destroy() {
    // Cleanup if necessary
}

/* ================== CARGAS ================== */
async function cargarMediosPago() {
    const res = await authFetch("/mediosdepago");
    const data = await res.json();

    medioPago.innerHTML = `<option value="">Seleccione...</option>`;
    data.forEach(mp =>
        medioPago.innerHTML += `<option value="${mp.idMedioPago}">${mp.nombre}</option>`
    );
}


/* ================== SUBMIT ================== */
let isSubmitting = false;

async function registrarGasto(e) {
    e.preventDefault();

    if (isSubmitting) return;

    if (!categoria.value || !monto.value || !medioPago.value)
        return Alerta.warning("Complete todos los campos obligatorios");

    const submitBtn = gastoForm.querySelector("button[type='submit']");
    const originalBtnHtml = submitBtn ? submitBtn.innerHTML : "";

    const data = {
        categoria: categoria.value,
        monto: Number(monto.value),
        proveedor: descripcion.value || "General",
        idMedioPago: Number(medioPago.value)
    };

    try {
        const key = beginFinancialIntent("gasto", data);
        if (!key) return;
        data.idempotencyKey = key;
        isSubmitting = true;
        if (submitBtn) {
            submitBtn.disabled = true;
            submitBtn.innerHTML = `
                <svg class="animate-spin h-5 w-5 text-white" xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24">
                    <circle class="opacity-25" cx="12" cy="12" r="10" stroke="currentColor" stroke-width="4"></circle>
                    <path class="opacity-75" fill="currentColor" d="M4 12a8 8 0 018-8V0C5.373 0 0 5.373 0 12h4zm2 5.291A7.962 7.962 0 014 12H0c0 3.042 1.135 5.824 3 7.938l3-2.647z"></path>
                </svg>
                <span>Registrando...</span>
            `;
        }

        const res = await authFetch("/gastos", {
            method: "POST",
            body: JSON.stringify(data)
        });

        if (!res.ok) {
            let mensaje = "Error al registrar gasto";
            try {
                const err = await res.json();
                mensaje = err.message || mensaje;
            } catch { }
            return Alerta.error(mensaje);
        }

        const resultado = await res.json();
        completeFinancialIntent("gasto", key);
        if (resultado.activo === false) Alerta.warning("La operación ya existía y el gasto está eliminado.");
        else Alerta.success("Gasto registrado correctamente");
        gastoForm.reset();

    } catch {
        Alerta.error("No se pudo conectar con el servidor");
    } finally {
        isSubmitting = false;
        if (submitBtn) {
            submitBtn.disabled = false;
            submitBtn.innerHTML = originalBtnHtml;
        }
    }
}
