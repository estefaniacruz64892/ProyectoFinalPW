/* Panel lateral compartido (consultas, historial y configuración): historial agrupado por fecha, búsqueda,
   renombrar y eliminar, panel contraíble, menú móvil y menú de usuario.
   Las páginas se conectan con los ganchos onAbrir / onNuevo / onRenombrado / onEliminado. */
const TizaLateral = (() => {
  const $ = (id) => document.getElementById(id);
  const shell = $("shell"), lista = $("lista-casos"), buscar = $("buscar-casos");
  const api = {
    casos: [], activo: null, cargado: false, sinPermiso: false,
    onAbrir: null, onNuevo: null, onRenombrado: null, onEliminado: null,
  };

  /* ---------- Datos de la cuenta ---------- */
  /* Aviso mientras el correo no esté confirmado (sin él no se puede recuperar la cuenta por correo). */
  function avisoCorreo(yo) {
    const area = document.querySelector(".area");
    if (yo.email_verificado || yo.rol === "admin" || !area) return;
    const caja = document.createElement("div");
    caja.className = "aviso-correo";
    caja.setAttribute("role", "status");
    const texto = document.createElement("span");
    texto.textContent = `Confirma tu correo ${yo.email} para poder recuperar tu cuenta si olvidas la contraseña.`;
    const reenviar = document.createElement("button");
    reenviar.type = "button"; reenviar.className = "btn btn-chico"; reenviar.textContent = "Reenviar enlace";
    reenviar.addEventListener("click", async () => {
      Tiza.cargando(reenviar, true, "Enviando…");
      try {
        await Tiza.api("/api/auth/verificar/reenviar", { metodo: "POST" });
        Tiza.aviso("Te enviamos un enlace nuevo. Revisa también el spam.");
      } catch (err) {
        if (err.estado === 409) { caja.remove(); Tiza.aviso(err.message); } else Tiza.aviso(err.message, "error");
      } finally { Tiza.cargando(reenviar, false); }
    });
    const corregir = document.createElement("a");
    corregir.className = "btn btn-secundario btn-chico"; corregir.href = "/configuracion#seguridad"; corregir.textContent = "Corregir correo";
    caja.append(texto, reenviar, corregir);
    area.prepend(caja);
  }

  api.yo = Tiza.api("/api/auth/yo").then((yo) => {
    avisoCorreo(yo);
    if (yo.suscripcion) {
      const fin = Tiza.fecha(yo.suscripcion.fin).toLocaleDateString("es-CO", { day: "numeric", month: "short" });
      $("usuario-plan").textContent = `${yo.suscripcion.nombre.replace(/\s*\(.*\)/, "")} · vence ${fin}`;
    } else if (yo.rol === "admin") {
      $("usuario-plan").textContent = "Administración";
    }
    return yo;
  });

  /* ---------- Historial ---------- */
  function avisarCambio() { document.dispatchEvent(new CustomEvent("tiza:casos", { detail: api.casos })); }

  api.recargar = async () => {
    try {
      api.casos = (await Tiza.api("/api/casos")).casos;
      api.sinPermiso = false;
    } catch (err) {
      api.casos = [];
      api.sinPermiso = err.estado === 402 || err.estado === 403;
      if (!api.sinPermiso) {
        lista.innerHTML = `<div class="lista-vacia">No se pudo cargar el historial.<br><button class="btn btn-fantasma btn-chico" data-reintentar>Reintentar</button></div>`;
        return;
      }
    }
    api.cargado = true;
    pintar();
    avisarCambio();
  };

  function pintar() {
    if (api.sinPermiso) {
      lista.innerHTML = `<div class="lista-vacia">Activa un plan para guardar y ver tus consultas.<br><a href="/planes">Ver planes</a></div>`;
      return;
    }
    const filtro = Tiza.normalizar(buscar.value.trim());
    const visibles = filtro ? api.casos.filter((c) => Tiza.normalizar(c.titulo).includes(filtro)) : api.casos;
    if (!api.casos.length) {
      lista.innerHTML = `<div class="lista-vacia">Aún no tienes consultas.<br>Las que inicies aparecerán aquí.</div>`;
      return;
    }
    if (!visibles.length) {
      lista.innerHTML = `<div class="lista-vacia">Sin resultados para «${Tiza.escapar(buscar.value.trim())}».</div>`;
      return;
    }
    lista.innerHTML = Tiza.agrupar(visibles).map(([grupo, casos]) => `<div class="grupo-titulo">${grupo}</div>` +
      casos.map((c) => `<div class="item-caso${c.id === api.activo ? " activo" : ""}" data-id="${c.id}">
        <a href="/app?caso=${c.id}" title="${Tiza.escapar(c.titulo)}" ${c.id === api.activo ? 'aria-current="page"' : ""}>${Tiza.escapar(c.titulo)}</a>
        <button class="btn-opciones" type="button" aria-label="Opciones de «${Tiza.escapar(c.titulo)}»" aria-haspopup="menu" aria-expanded="false">${Tiza.ico("mas-opciones", "ico-s")}</button>
      </div>`).join("")).join("");
  }

  api.marcarActivo = (id) => { api.activo = id; pintar(); };
  api.titulo = (id) => api.casos.find((c) => c.id === id)?.titulo;

  api.renombrar = async (id) => {
    const actual = api.titulo(id) || "";
    const titulo = await Tiza.dialogo({ titulo: "Cambiar título", texto: "Un título claro te ayuda a encontrar la consulta después.",
      campo: { etiqueta: "Título de la consulta", valor: actual, max: 120 }, confirmar: "Guardar" });
    if (!titulo || titulo === actual) return;
    try {
      const r = await Tiza.api(`/api/casos/${id}`, { metodo: "PATCH", cuerpo: { titulo } });
      const caso = api.casos.find((c) => c.id === id);
      if (caso) caso.titulo = r.titulo;
      pintar(); avisarCambio();
      api.onRenombrado?.(id, r.titulo);
      Tiza.aviso("Título actualizado.");
    } catch (err) { Tiza.aviso(err.message, "error"); }
  };

  api.eliminar = async (id) => {
    const ok = await Tiza.confirmar({ titulo: "¿Eliminar esta consulta?",
      texto: `Se eliminarán «${api.titulo(id) || "la consulta"}», sus mensajes, adjuntos y documentos. Esta acción no se puede deshacer.`,
      confirmar: "Eliminar", peligro: true });
    if (!ok) return;
    try {
      await Tiza.api(`/api/casos/${id}`, { metodo: "DELETE" });
      api.casos = api.casos.filter((c) => c.id !== id);
      if (api.activo === id) api.activo = null;
      pintar(); avisarCambio();
      api.onEliminado?.(id);
      Tiza.aviso("Consulta eliminada.");
    } catch (err) { Tiza.aviso(err.message, "error"); }
  };

  api.opciones = (id, ancla) => Tiza.menu(ancla, [
    { texto: "Cambiar título", icono: "editar", accion: () => api.renombrar(id) },
    "-",
    { texto: "Eliminar", icono: "eliminar", peligro: true, accion: () => api.eliminar(id) },
  ]);

  lista.addEventListener("click", (e) => {
    if (e.target.closest("[data-reintentar]")) { api.recargar(); return; }
    const item = e.target.closest(".item-caso");
    if (!item) return;
    const id = Number(item.dataset.id);
    const opciones = e.target.closest(".btn-opciones");
    if (opciones) { e.preventDefault(); api.opciones(id, opciones); return; }
    if (e.target.closest("a") && api.onAbrir && !e.metaKey && !e.ctrlKey) {
      e.preventDefault();
      api.cerrarMovil();
      api.onAbrir(id);
    }
  });
  buscar.addEventListener("input", pintar);
  buscar.addEventListener("keydown", (e) => { if (e.key === "Escape") { buscar.value = ""; pintar(); } });

  /* ---------- Nueva consulta ---------- */
  $("btn-nuevo").addEventListener("click", (e) => {
    if (!api.onNuevo) return;
    e.preventDefault();
    api.cerrarMovil();
    api.onNuevo();
  });

  /* ---------- Panel contraíble (escritorio) y menú desplegable (móvil) ---------- */
  const contraer = (valor) => {
    shell.classList.toggle("contraido", valor);
    $("btn-contraer").setAttribute("aria-label", valor ? "Expandir panel lateral" : "Contraer panel lateral");
    $("btn-contraer").title = valor ? "Expandir panel" : "Contraer panel";
  };
  contraer(Tiza.pref("lateralContraido", false));
  $("btn-contraer").addEventListener("click", () => {
    const valor = !shell.classList.contains("contraido");
    contraer(valor);
    Tiza.guardarPref("lateralContraido", valor);
  });
  api.abrirMovil = () => { shell.classList.add("lateral-abierto"); buscar.focus({ preventScroll: true }); };
  api.cerrarMovil = () => shell.classList.remove("lateral-abierto");
  $("velo").addEventListener("click", api.cerrarMovil);
  document.addEventListener("click", (e) => { if (e.target.closest("[data-abrir-lateral]")) api.abrirMovil(); });
  document.addEventListener("keydown", (e) => {
    if (e.key === "Escape") api.cerrarMovil();
    if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "k") {  // Ctrl/⌘ + K: buscar consultas
      e.preventDefault();
      if (matchMedia("(max-width: 900px)").matches) api.abrirMovil();
      else { contraer(false); buscar.focus(); }
    }
  });

  /* ---------- Usuario y ayuda ---------- */
  const usuario = $("btn-usuario");
  usuario.addEventListener("click", () => Tiza.menu(usuario, [
    { cabecera: `<strong>${Tiza.escapar(usuario.dataset.nombre)}</strong><span>${Tiza.escapar(usuario.dataset.email)}</span>` },
    { texto: "Configuración", icono: "ajustes", href: "/configuracion" },
    { texto: "Mi plan", icono: "tarjeta", href: "/planes" },
    { texto: "Ayuda y documentación", icono: "ayuda", accion: () => $("modal-ayuda").showModal() },
    "-",
    { texto: "Cerrar sesión", icono: "salir", href: "#", salir: true },
  ]));
  $("btn-ayuda").addEventListener("click", () => $("modal-ayuda").showModal());

  api.recargar();
  return api;
})();
