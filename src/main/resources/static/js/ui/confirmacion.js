export function confirmarAccion({ titulo, contenido, accion = "Confirmar", accionId }) {
  const dialogo = document.createElement("dialog");
  dialogo.className = "confirmacion-nexo";
  dialogo.setAttribute("aria-labelledby", "tituloConfirmacionNexo");
  dialogo.innerHTML = `
    <h2 id="tituloConfirmacionNexo"></h2>
    <div class="confirmacion-contenido"></div>
    <form method="dialog" class="confirmacion-acciones">
      <button class="btn-secondary" value="cancelar" autofocus>Cancelar</button>
      <button class="btn-primary" value="confirmar"></button>
    </form>`;
  dialogo.querySelector("h2").textContent = titulo;
  dialogo.querySelector(".confirmacion-contenido").append(contenido);
  const aceptar = dialogo.querySelector('button[value="confirmar"]');
  aceptar.textContent = accion;
  if (accionId) {
    aceptar.dataset.accion = `confirmar-${accionId}`;
    dialogo.querySelector('button[value="cancelar"]').dataset.accion = `cancelar-${accionId}`;
  }
  document.body.append(dialogo);
  return new Promise(resolve => {
    const cancelar = () => dialogo.close("cancelar");
    window.addEventListener("hashchange", cancelar, { once: true });
    dialogo.addEventListener("close", () => {
      window.removeEventListener("hashchange", cancelar);
      dialogo.remove();
      resolve(dialogo.returnValue === "confirmar");
    }, { once: true });
    dialogo.showModal();
  });
}
