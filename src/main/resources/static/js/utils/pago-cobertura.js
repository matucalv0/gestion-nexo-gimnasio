import { formatDate } from "./date-utils.js";
import { createFinancialIntent, completeFinancialIntent, offerPendingFinancialIntents, pendingFinancialIntents } from "./financial-intent.js";
import { confirmarAccion } from "../ui/confirmacion.js";

export function modalidadPredeterminada(socio) {
  return socio?.tieneMembresiaVigente || socio?.ultimaMembresiaVencimiento
    || socio?.contratacionesFuturas?.length ? "CONTINUAR" : "HOY";
}

export function ajustarFechaPersonalizada(modalidad, input) {
  if (!input) return;
  input.hidden = modalidad !== "PERSONALIZADA";
  input.disabled = input.hidden;
}

export function textoImpacto(impacto, esReversion = false) {
  if (!impacto) return "";
  if (!impacto.inicio && impacto.monto != null) return `Cotización de productos: ${formatImporte(impacto.monto)}.`;
  const encabezado = `${esReversion ? "Cobertura asociada al pago" : "Nueva cobertura"}${impacto.plan ? ` · ${impacto.plan}` : ""}: ${formatDate(impacto.inicio)} al ${formatDate(impacto.fin)}.`;
  const cambios = (impacto.cambios ?? []).map((cambio) => {
    const anterior = `${formatDate(cambio.inicioAnterior)} al ${formatDate(cambio.finAnterior)}`;
    const nuevo = `${formatDate(cambio.nuevoInicio)} al ${formatDate(cambio.nuevoFin)}`;
    if (cambio.operacion === "REEMPLAZO") {
      const fin = cambio.activo ? `quedará hasta el ${formatDate(cambio.nuevoFin)}` : "quedará sin cobertura";
      return `• ${cambio.plan || "Membresía vigente"} (${anterior}): ${fin}. Se pierden ${cambio.diasPerdidos} ${cambio.diasPerdidos === 1 ? "día" : "días"}; no se trasladan.`;
    }
    return `• ${cambio.plan || "Membresía futura"}: ${anterior} → ${nuevo}.`;
  });
  const pendientes = impacto.pendientesAtribuibles == null ? []
    : [`Asistencias pendientes que se podrán validar: ${impacto.pendientesAtribuibles}.`];
  return [encabezado, ...cambios, ...pendientes].join("\n");
}

function mostrarImpacto(panel, texto, advertencia = false) {
  if (!panel) return;
  panel.textContent = texto;
  panel.hidden = !texto;
  panel.dataset.estado = advertencia ? "advertencia" : "";
}

export function crearVistaPreviaCobertura(panel, transport, alCotizar) {
  let solicitud;
  return {
    actualizar(comando, { renovar = false } = {}) {
      const cuerpo = comando ? comandoSinConfirmacion(comando) : null;
      if (!cuerpo) {
        solicitud = null;
        mostrarImpacto(panel, "");
        return;
      }
      if (!renovar && solicitud?.cuerpo === cuerpo) return solicitud.resultado;
      const actual = { cuerpo };
      solicitud = actual;
      mostrarImpacto(panel, "Consultando impacto sobre la cobertura…");
      actual.resultado = (async () => {
        let impacto;
        let error;
        try {
          const respuesta = await transport("/pagos/vista-previa-cobertura", { method: "POST", body: cuerpo });
          impacto = await respuesta.json();
          if (!respuesta.ok || !impacto?.token) error = impacto?.message || "No se pudo consultar la cobertura.";
        } catch {
          error = "No se pudo consultar la cobertura. Volvé a intentar.";
        }
        if (solicitud !== actual || !panel.isConnected) return null;
        if (error) {
          solicitud = null;
          mostrarImpacto(panel, error, true);
          return null;
        }
        mostrarImpacto(panel, textoImpacto(impacto), impacto.cambios?.some(c => c.diasPerdidos > 0));
        alCotizar?.(impacto);
        return impacto;
      })();
      return actual.resultado;
    },
    vigente(comando) {
      return panel.isConnected && solicitud?.cuerpo === comandoSinConfirmacion(comando);
    },
    invalidar() {
      solicitud = null;
    },
    reflejarCambio(impacto) {
      solicitud = null;
      alCotizar?.(impacto);
    },
  };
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

async function descartarConfirmacionObsoleta(slot, key, response, panel, alertas, puedeMostrar = () => true) {
  if (response.status !== 409) return null;
  const error = await response.clone().json().catch(() => null);
  // Solo esta respuesta garantiza que el comando se rechazó antes de registrar el pago.
  if (!error?.impacto?.token) return null;
  completeFinancialIntent(slot, key);
  if (puedeMostrar()) {
    mostrarImpacto(panel, `El impacto del pago cambió. Revisá la nueva vista previa y volvé a confirmar.\n${textoImpacto(error.impacto)}`, true);
  }
  alertas.warning("El pago cambió. Revisá la vista previa actualizada antes de confirmar.");
  return error.impacto;
}

async function descartarSuperposicionDefinitiva(slot, key, response, alertas) {
  if (response.status !== 409) return false;
  const error = await response.clone().json().catch(() => null);
  if (error?.codigo !== "COBERTURA_RETROACTIVA_SUPERPUESTA_SIN_ESCRITURA") return false;
  completeFinancialIntent(slot, key);
  alertas.error(textoParaAlerta(error.message || "La cobertura se superpone con otra membresía."));
  return true;
}

export async function permiteCoberturaAnterior(transport) {
  try {
    const respuesta = await transport("/pagos/capacidades");
    return respuesta.ok && (await respuesta.json()).coberturaRetroactivaCobroActual === true;
  } catch {
    return false;
  }
}

export function recuperarPagosPendientes(slot, transport, alertas, panel) {
  const vigente = () => panel?.isConnected;
  return offerPendingFinancialIntents(slot, "/pagos", transport, alertas,
    async (response, key) => await descartarSuperposicionDefinitiva(slot, key, response, alertas)
      || await descartarConfirmacionObsoleta(slot, key, response, panel, alertas),
    mensaje => vigente() && confirmarAccion({
      titulo: "Pago pendiente de verificar", contenido: mensaje, accion: "Reintentar pago",
    }));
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

export async function registrarPagoConCobertura({ slot, comando, transport, alertas, panel, vistaPrevia, medio }) {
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
    const impacto = await vistaPrevia.actualizar(comando, { renovar: Boolean(anterior) });
    if (!panel.isConnected || impacto?.monto == null) return null;
    const contenido = document.createElement("div");
    const importe = document.createElement("strong");
    importe.textContent = `Importe: ${formatImporte(impacto.monto)}${medio ? ` · ${medio}` : ""}`;
    contenido.append(importe);
    if (comando.fechaCobro) {
      const auditoria = document.createElement("p");
      auditoria.className = "impacto-cobertura";
      const neto = comando.detalles.find(d => d.idMembresia != null).precioUnitario;
      const referencia = impacto.precioCatalogoMembresia;
      auditoria.textContent = [`Fecha efectiva del cobro: ${formatDate(comando.fechaCobro)}`,
        "Se guardará el momento real de registro.", `Motivo: ${comando.motivoRegistroTardio}`,
        comando.referenciaCobro ? `Referencia: ${comando.referenciaCobro}` : "",
        referencia != null && referencia !== neto
          ? `Membresía abonada: ${formatImporte(neto)} · Precio actual de referencia: ${formatImporte(referencia)}` : "",
      ].filter(Boolean).join("\n");
      contenido.append(auditoria);
    }
    if (!anterior && pendientes.length) {
      const nota = document.createElement("p");
      nota.textContent = "Hay otros pagos pendientes de verificar. Este pago será una operación independiente.";
      contenido.append(nota);
    }
    const resumen = document.createElement("p");
    resumen.className = "impacto-cobertura";
    mostrarImpacto(resumen, textoImpacto(impacto),
      impacto?.cambios?.some(c => c.diasPerdidos > 0));
    contenido.append(resumen);
    if (!await confirmarAccion({ titulo: "Revisá el pago antes de registrarlo", contenido, accion: "Confirmar pago", accionId: "pago" })) return null;
    if (!panel.isConnected || !vistaPrevia.vigente(comando)) return null;
    payload = { ...comando, confirmacionImpacto: impacto.token };
    key = createFinancialIntent(slot, payload);
  }

  try {
    const respuesta = await transport("/pagos", {
      method: "POST", body: JSON.stringify({ ...payload, idempotencyKey: key }),
    });
    if (!respuesta.ok) {
      if (await descartarSuperposicionDefinitiva(slot, key, respuesta, alertas)) return null;
      const vigente = () => vistaPrevia.vigente(comando);
      const cambio = await descartarConfirmacionObsoleta(slot, key, respuesta, panel, alertas, vigente);
      if (cambio) {
        if (vigente()) vistaPrevia.reflejarCambio(cambio);
        return null;
      }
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

export function formatImporte(monto) {
  return new Intl.NumberFormat("es-AR", { style: "currency", currency: "ARS" }).format(monto);
}
