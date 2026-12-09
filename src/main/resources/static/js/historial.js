/* Página de historial: lista completa agrupada por fecha, búsqueda, cambiar título y eliminar. */
(() => {
  const tabla = document.getElementById("tabla-historial");
  const filtro = document.getElementById("filtro-historial");
  const resumen = document.getElementById("resumen-historial");

  function pintar() {
    if (TizaLateral.sinPermiso) {
      tabla.innerHTML = `<div class="tarjeta vacio"><div class="icono-estado">${Tiza.ico("candado", "ico-l")}</div>
        <h2>Activa un plan para ver tu historial</h2><p>Con una suscripción activa tus consultas se guardan cifradas y las encuentras aquí.</p>
        <a class="btn" href="/planes">Ver planes</a></div>`;
      return;
    }
    const casos = TizaLateral.casos;
    resumen.textContent = casos.length
      ? `${casos.length} consulta${casos.length === 1 ? "" : "s"} guardada${casos.length === 1 ? "" : "s"} cifrada${casos.length === 1 ? "" : "s"}, ordenadas por actividad reciente.`
      : "Todas tus consultas, guardadas cifradas y ordenadas por actividad reciente.";
    if (!casos.length) {
      tabla.innerHTML = `<div class="tarjeta vacio"><div class="icono-estado">${Tiza.ico("mensaje", "ico-l")}</div>
        <h2>Aún no tienes consultas</h2><p>Cuando inicies una consulta, aparecerá aquí para que puedas retomarla cuando quieras.</p>
        <a class="btn" href="/app">${Tiza.ico("mas")} Iniciar una consulta</a></div>`;
      return;
    }
    const q = Tiza.normalizar(filtro.value.trim());
    const visibles = q ? casos.filter((c) => Tiza.normalizar(c.titulo).includes(q)) : casos;
    if (!visibles.length) {
      tabla.innerHTML = `<div class="tarjeta vacio"><div class="icono-estado">${Tiza.ico("buscar", "ico-l")}</div>
        <h2>Sin resultados</h2><p>No hay consultas con «${Tiza.escapar(filtro.value.trim())}» en el título.</p>
        <button class="btn btn-secundario" type="button" data-limpiar>Limpiar búsqueda</button></div>`;
      return;
    }
    tabla.innerHTML = `<div class="tabla-casos">${Tiza.agrupar(visibles).map(([grupo, lista]) =>
      `<div class="grupo-titulo">${grupo}</div>` + lista.map((c) => `<div class="fila-caso" data-id="${c.id}">
        <span class="icono-fila">${Tiza.ico("mensaje")}</span>
        <a href="/app?caso=${c.id}">${Tiza.escapar(c.titulo)}</a>
        <time datetime="${Tiza.fecha(c.actualizado).toISOString()}" title="Creada: ${Tiza.fecha(c.creado).toLocaleString("es-CO")}">${Tiza.fechaCorta(c.actualizado)}</time>
        <button class="btn btn-fantasma btn-icono btn-chico btn-opciones" type="button" aria-label="Opciones de «${Tiza.escapar(c.titulo)}»" aria-haspopup="menu" aria-expanded="false">${Tiza.ico("mas-opciones")}</button>
      </div>`).join("")).join("")}</div>`;
  }

  tabla.addEventListener("click", (e) => {
    if (e.target.closest("[data-limpiar]")) { filtro.value = ""; pintar(); filtro.focus(); return; }
    const b = e.target.closest(".btn-opciones");
    if (b) TizaLateral.opciones(Number(b.closest(".fila-caso").dataset.id), b);
  });
  filtro.addEventListener("input", pintar);
  document.addEventListener("tiza:casos", pintar);
  if (TizaLateral.cargado) pintar();
})();
