// Pending commands are tab-scoped and survive reload.
function storageKey(slot) { return `nexo.financial-intent.${slot}`; }

export function pendingFinancialIntents(slot) {
  const raw = sessionStorage.getItem(storageKey(slot));
  if (!raw) return [];
  const parsed = JSON.parse(raw);
  return Array.isArray(parsed) ? parsed : [parsed]; // N1.1 single-entry format
}

export function beginFinancialIntent(slot, command) {
  const serialized = JSON.stringify(command);
  const pending = pendingFinancialIntents(slot);
  const same = pending.find(entry => entry.command === serialized);
  if (same && window.confirm("Hay una operación pendiente con estos datos. ¿Reintentarla?")) return same.key;
  if (pending.length) {
    if (!window.confirm("Hay operaciones pendientes que pueden haberse registrado. ¿Crear una intención nueva sin borrar las pendientes?")) {
      return null;
    }
  }
  if (!window.crypto?.randomUUID) {
    throw new Error("No se puede generar una identidad segura para esta operación");
  }
  const key = window.crypto.randomUUID();
  pending.push({ key, command: serialized });
  sessionStorage.setItem(storageKey(slot), JSON.stringify(pending));
  return key;
}

export function completeFinancialIntent(slot, key) {
  const remaining = pendingFinancialIntents(slot).filter(entry => entry.key !== key);
  if (remaining.length) sessionStorage.setItem(storageKey(slot), JSON.stringify(remaining));
  else sessionStorage.removeItem(storageKey(slot));
}

export async function offerPendingFinancialIntents(slot, endpoint, transport, alerts) {
  for (const entry of pendingFinancialIntents(slot)) {
    if (!window.confirm(`Hay una operación pendiente (${entry.key}). ¿Reintentar su comando original?`)) continue;
    try {
      const command = JSON.parse(entry.command);
      const response = await transport(endpoint, {
        method: "POST",
        body: JSON.stringify({ ...command, idempotencyKey: entry.key }),
      });
      if (!response.ok) {
        alerts.error(`No se pudo resolver la operación pendiente (HTTP ${response.status}). Se conserva para revisión.`);
        continue;
      }
      const result = await response.json();
      completeFinancialIntent(slot, entry.key);
      alerts.success(`Operación pendiente resuelta. Estado: ${result.estado ?? (result.activo === false ? "eliminada" : "registrada")}.`);
    } catch {
      alerts.error("Resultado incierto: la operación pendiente se conserva para reintentar.");
    }
  }
}
