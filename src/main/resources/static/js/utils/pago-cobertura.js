import { formatDate } from "./date-utils.js";
import { createFinancialIntent, completeFinancialIntent, offerPendingFinancialIntents, pendingFinancialIntents } from "./financial-intent.js";

export function modalidadPredeterminada(socio) {
  return socio?.tieneMembresiaVigente === false ? "HOY" : "CONTINUAR";
}

export function ajustarFechaPersonalizada(modalidad, input) {
  if (!input) return;
  input.hidden = modalidad !== "PERSONALIZADA";
  input.disabled = input.hidden;
}

export function textoImpacto(impacto, esReversion = false) {
  if (!impacto) return "";
  const encabezado = `${esReversion ? "Cobertura asociada al pago" : "Nueva cobertura"}: ${formatDate(impacto.inicio)} al ${formatDate(impacto.fin)}.`;
  const cambios = (impacto.cambios ?? []).map((cambio) => {
    const anterior = `${formatDate(cambio.inicioAnterior)} al ${formatDate(cambio.finAnterior)}`;
    const nuevo = `${formatDate(cambio.nuevoInicio)} al ${formatDate(cambio.nuevoFin)}`;
    if (cambio.operacion === "REEMPLAZO") {
      const fin = cambio.activo ? `quedará hasta el ${formatDate(cambio.nuevoFin)}` : "quedará sin cobertura";
      return `• Período ${anterior}: ${fin}. Se pierden ${cambio.diasPerdidos} día(s); no se trasladan.`;
    }
    return `• Período ${anterior} → ${nuevo}.`;
  });
  return [encabezado, ...cambios].join("\n");
}

function mostrarImpacto(panel, texto) {
  if (!panel) return;
  panel.textContent = texto;
  panel.hidden = !texto;
}

export function textoReversion(detalles) {
  const efectos = ["El cambio es administrativo. No devuelve dinero."];
  if (!detalles || detalles.some(d => d.idMembresia != null)) {
    efectos.push("Si hay una membresía asociada, se retirará su cobertura. Se reprogramarán los períodos futuros afectados cuando sea posible y se revisarán las asistencias correspondientes.");
  }
  if (!detalles || detalles.some(d => d.idProducto != null)) {
    efectos.push("Si hay productos asociados, se reintegrarán sus unidades al stock.");
  }
  return efectos.join(" ");
}

export function mensajeReversion(error, alternativa) {
  const mensaje = error?.message || alternativa;
  return error?.impacto ? `${mensaje}\n${textoImpacto(error.impacto, true)}` : mensaje;
}

// Alerta.mensaje admite HTML. Escapar cualquier texto procedente del servidor.
export function textoParaAlerta(texto) {
  return String(texto).replace(/[&<>"']/g, caracter =>
    ({"&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;"})[caracter]);
}

async function descartarConfirmacionObsoleta(slot, key, response, panel, alertas) {
  if (response.status !== 409) return false;
  const error = await response.clone().json().catch(() => null);
  // Solo esta respuesta garantiza que el comando se rechazó antes de registrar el pago.
  if (!error?.impacto?.token) return false;
  completeFinancialIntent(slot, key);
  mostrarImpacto(panel, `La cobertura cambió. Revisá el nuevo impacto y volvé a confirmar.\n${textoImpacto(error.impacto)}`);
  alertas.warning("La cobertura cambió. Revisá el impacto actualizado antes de confirmar.");
  return true;
}

export function recuperarPagosPendientes(slot, transport, alertas, panel) {
  return offerPendingFinancialIntents(slot, "/pagos", transport, alertas,
    (response, key) => descartarConfirmacionObsoleta(slot, key, response, panel, alertas));
}

function comandoSinConfirmacion(comando) {
  const base = { ...comando };
  delete base.confirmacionImpacto;
  return JSON.stringify(base);
}

function elegirIntencionPendiente() {
  const dialogo = document.createElement("dialog");
  dialogo.className = "m-auto w-11/12 max-w-md rounded-xl border border-[#333] bg-[#111] p-5 text-white backdrop:bg-black/70";
  dialogo.setAttribute("aria-label", "Operación de pago pendiente");
  dialogo.innerHTML = `
    <p class="mb-4">Hay un pago pendiente con estos datos. Puede haberse registrado. ¿Cómo querés continuar?</p>
    <form method="dialog" class="flex flex-col gap-2">
      <button class="btn-secondary" value="reintentar">Reintentar la operación pendiente</button>
      <button class="btn-secondary" value="nueva">Registrar una operación nueva independiente</button>
      <button class="btn-secondary" value="cancelar" autofocus>Cancelar</button>
    </form>`;
  document.body.append(dialogo);
  const cancelar = () => dialogo.close("cancelar");
  return new Promise(resolve => {
    window.addEventListener("hashchange", cancelar, { once: true });
    dialogo.addEventListener("close", () => {
      window.removeEventListener("hashchange", cancelar);
      dialogo.remove();
      resolve(dialogo.returnValue || "cancelar");
    }, { once: true });
    dialogo.showModal();
  });
}

export async function registrarPagoConCobertura({ slot, comando, transport, alertas, panel }) {
  // Consultar pendientes antes de una vista previa: la primera solicitud pudo haber
  // cambiado la cobertura al confirmar. Reintentar no debe recalcular ese comando.
  const pendientes = pendingFinancialIntents(slot);
  const anterior = pendientes.find(entry =>
    comandoSinConfirmacion(JSON.parse(entry.command)) === comandoSinConfirmacion(comando));
  const eleccion = anterior ? await elegirIntencionPendiente() : "nueva";
  if (eleccion === "cancelar") return null;

  let key;
  let payload = comando;
  if (eleccion === "reintentar") {
    key = anterior.key;
    payload = JSON.parse(anterior.command);
  } else {
    if (!anterior && pendientes.length &&
        !window.confirm("Hay otras operaciones pendientes. ¿Registrar un pago nuevo sin borrar las pendientes?")) return null;
    if (comando.detalles.some(d => d.idMembresia != null)) {
      const respuesta = await transport("/pagos/vista-previa-cobertura", {
        method: "POST", body: JSON.stringify(comando),
      });
      const impacto = await respuesta.json().catch(() => null);
      if (!respuesta.ok || !impacto?.token) {
        alertas.error(textoParaAlerta(impacto?.message || "No se pudo calcular la nueva cobertura."));
        return null;
      }
      const resumen = textoImpacto(impacto);
      mostrarImpacto(panel, resumen);
      if (!window.confirm(`${resumen}\n\n¿Confirmás este pago y sus efectos sobre la cobertura?`)) return null;
      payload = { ...comando, confirmacionImpacto: impacto.token };
    }
    key = createFinancialIntent(slot, payload);
  }

  try {
    const respuesta = await transport("/pagos", {
      method: "POST", body: JSON.stringify({ ...payload, idempotencyKey: key }),
    });
    if (!respuesta.ok) {
      if (await descartarConfirmacionObsoleta(slot, key, respuesta, panel, alertas)) return null;
      const error = await respuesta.json().catch(() => null);
      alertas.error(textoParaAlerta(error?.message || "No se pudo resolver el pago. Se conserva para reintentar."));
      return null;
    }
    const resultado = await respuesta.json();
    if (resultado?.idPago == null) throw new Error("Respuesta de pago incompleta");
    completeFinancialIntent(slot, key);
    mostrarImpacto(panel, "");
    return resultado;
  } catch {
    alertas.error("El resultado del pago es incierto. Se conserva para reintentar el mismo pago.");
    return null;
  }
}
