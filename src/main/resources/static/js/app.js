/* Espacio de consultas: estado inicial, conversación, respuestas estructuradas, fuentes, acciones y redactor.
   Toda la comunicación con el modelo pasa por la API del backend (/api/casos...): el frontend no conoce
   el proveedor de IA, el RAG ni la base de conocimiento. */
(() => {
  const $ = (id) => document.getElementById(id);
  const el = {
    conversacion: $("conversacion"), hilo: $("hilo"), bienvenida: $("bienvenida"), soportes: $("soportes"),
    titulo: $("titulo-caso"), estado: $("estado-caso"), texto: $("texto"), form: $("form-consulta"), enviar: $("btn-enviar"),
    archivo: $("archivo"), adjuntar: $("btn-adjuntar"), pendiente: $("adjunto-pendiente"), ragCtl: $("rag-ctl"),
    usarRag: $("usar-rag"), btnDoc: $("btn-documento"), opciones: $("btn-opciones-caso"), modalDoc: $("modal-doc"),
  };
  const estado = { casoId: null, permisos: new Set(), enviando: false, mensajes: 0, adjunto: null, ultimoDoc: "" };
  const LOGO = document.querySelector(".lateral .marca img")?.src || "";

  const AVISO_SUSPENDIDA = "Tu cuenta está suspendida. Puedes revisar tu historial, pero no hacer consultas nuevas. Escríbenos para reactivarla.";
  /** Borra la alerta; si la cuenta está suspendida, deja el aviso fijo. */
  function limpiarAlerta() {
    if (estado.suspendida) Tiza.alerta(AVISO_SUSPENDIDA, "info");
    else Tiza.alerta("");
  }

  /* ---------- Cabecera de la conversación ---------- */
  function ponerTitulo(texto, editable) {
    el.titulo.querySelector("span").textContent = texto;
    el.titulo.title = editable ? "Cambiar título" : texto;
    el.titulo.toggleAttribute("data-editable", editable);
    document.title = `${texto} · Tiza IA`;
  }
  function actualizarEstado() {
    const hay = estado.casoId !== null;
    el.estado.classList.toggle("oculto", !hay);
    el.opciones.classList.toggle("oculto", !hay);
    el.btnDoc.disabled = !hay;
    if (hay) {
      el.estado.querySelector("span").innerHTML =
        `<span class="txt-largo">Guardada cifrada · </span>${estado.mensajes} mensaje${estado.mensajes === 1 ? "" : "s"}`;
    }
  }

  /* ---------- Render de mensajes ---------- */
  function scrollAlFinal() { el.conversacion.scrollTop = el.conversacion.scrollHeight; }

  function nodoUsuario(texto, creado) {
    const art = document.createElement("article");
    art.className = "msg msg-usuario";
    art.innerHTML = `<span class="sr">Tú dijiste:</span><div class="burbuja">${Tiza.escapar(texto)}</div>
      <span class="msg-hora">${Tiza.hora(creado)}</span>`;
    return art;
  }

  function autorIA(hora = "") {
    return `<div class="msg-autor"><img src="${LOGO}" alt="">Tiza IA${hora ? `<span class="msg-hora">· ${hora}</span>` : ""}</div>`;
  }

  function fuentesHTML(fuentes) {
    return `<div class="fuentes oculto"><h4>${Tiza.ico("libro", "ico-s")} Fuentes consultadas</h4><ol>${fuentes.map((f) => `<li class="fuente">
        <strong>${Tiza.escapar(f.titulo)}</strong>
        ${f.apartado ? `<span>Apartado: ${Tiza.escapar(f.apartado)}</span>` : ""}
        <span>Referencia: ${Tiza.escapar(f.fuente)}</span>
        ${f.enlace ? `<a href="${Tiza.escapar(f.enlace)}" target="_blank" rel="noopener noreferrer">Ver documento original ${Tiza.ico("externo")}</a>` : ""}
      </li>`).join("")}</ol>
      <p class="nota-fuentes">Resúmenes de referencia de la base de conocimiento de Tiza IA. Verifica siempre el texto oficial vigente.</p></div>`;
  }

  function nodoIA(m) {
    const art = document.createElement("article");
    art.className = "msg msg-ia";
    art.dataset.id = m.id;
    art._texto = m.texto;
    const fuentes = m.fuentes || [];
    art.innerHTML = `${autorIA(Tiza.hora(m.creado))}
      <div class="respuesta">${Tiza.respuestaEstructurada(m.texto)}</div>
      <div class="acciones-msg">
        <button class="btn btn-fantasma btn-icono" type="button" data-accion="copiar" title="Copiar respuesta" aria-label="Copiar respuesta">${Tiza.ico("copiar")}</button>
        <button class="btn btn-fantasma btn-icono" type="button" data-accion="regenerar" title="Volver a generar" aria-label="Volver a generar la respuesta">${Tiza.ico("regenerar")}</button>
        <button class="btn btn-fantasma btn-icono${m.valoracion === 1 ? " marcado" : ""}" type="button" data-accion="valorar" data-valor="1" title="Respuesta útil" aria-label="Respuesta útil" aria-pressed="${m.valoracion === 1}">${Tiza.ico("util")}</button>
        <button class="btn btn-fantasma btn-icono${m.valoracion === -1 ? " marcado" : ""}" type="button" data-accion="valorar" data-valor="-1" title="Respuesta no útil" aria-label="Respuesta no útil" aria-pressed="${m.valoracion === -1}">${Tiza.ico("no-util")}</button>
        ${fuentes.length ? `<button class="btn-fuentes" type="button" data-accion="fuentes" aria-expanded="false">${Tiza.ico("libro")} Fuentes consultadas (${fuentes.length}) ${Tiza.ico("abajo")}</button>` : ""}
      </div>
      ${fuentes.length ? fuentesHTML(fuentes) : ""}`;
    return art;
  }

  function nodoPensando() {
    const art = document.createElement("article");
    art.className = "msg msg-ia pensando";
    art.innerHTML = `${autorIA()}<div class="respuesta"><span class="puntos"><i></i><i></i><i></i></span>
      <span>Tiza IA está analizando tu consulta…</span></div>`;
    return art;
  }

  function nodoError(mensaje, reintentar) {
    const art = document.createElement("article");
    art.className = "msg msg-ia msg-error";
    art.innerHTML = `${autorIA()}<div class="respuesta">${Tiza.ico("alerta")}<span>${Tiza.escapar(mensaje)}</span></div>`;
    if (reintentar) {
      const b = Object.assign(document.createElement("button"), { type: "button", className: "btn btn-secundario btn-chico" });
      b.innerHTML = `${Tiza.ico("regenerar", "ico-s")} Reintentar`;
      b.addEventListener("click", reintentar);
      art.querySelector(".respuesta").appendChild(b);
    }
    return art;
  }

  /* Solo la última respuesta de la IA se puede volver a generar. */
  function marcarUltima() {
    const ias = el.hilo.querySelectorAll(".msg-ia[data-id]");
    ias.forEach((n, i) => n.querySelector('[data-accion="regenerar"]')?.classList.toggle("oculto", i !== ias.length - 1));
  }

  function pintarSoportes(lista) {
    el.soportes.classList.toggle("oculto", !lista.length);
    el.soportes.innerHTML = lista.length ? `<span>Soportes del caso:</span>` + lista.map((a) =>
      `<a href="/api/adjuntos/${a.id}" title="Descargar (${Math.max(1, Math.ceil(a.tamano / 1024))} KB)">${Tiza.ico("archivo")}${Tiza.escapar(a.nombre)}</a>`).join("") : "";
  }

  function limpiarHilo() {
    el.hilo.querySelectorAll(".msg").forEach((n) => n.remove());
    pintarSoportes([]);
  }

  /* ---------- Modos ---------- */
  function modoNuevo() {
    estado.casoId = null;
    estado.mensajes = 0;
    limpiarHilo();
    el.hilo.classList.add("oculto");
    el.bienvenida.classList.remove("oculto");
    ponerTitulo("Nueva consulta", false);
    actualizarEstado();
    limpiarAlerta();
    TizaLateral.marcarActivo(null);
    history.replaceState(null, "", "/app");
    el.texto.focus();
  }

  async function abrirCaso(id) {
    if (estado.enviando) return;
    limpiarAlerta();
    el.bienvenida.classList.add("oculto");
    el.hilo.classList.remove("oculto");
    limpiarHilo();
    const carga = Object.assign(document.createElement("div"), { className: "msg", innerHTML: '<span class="spinner"></span>' });
    el.hilo.appendChild(carga);
    TizaLateral.marcarActivo(id);
    try {
      const caso = await Tiza.api(`/api/casos/${id}`);
      carga.remove();
      estado.casoId = id;
      estado.mensajes = caso.mensajes.length;
      caso.mensajes.forEach((m) => el.hilo.appendChild(m.autor === "user" ? nodoUsuario(m.texto, m.creado) : nodoIA(m)));
      pintarSoportes(caso.adjuntos);
      marcarUltima();
      ponerTitulo(TizaLateral.titulo(id) || caso.mensajes[0]?.texto.split("\n")[0].slice(0, 80) || "Consulta", true);
      actualizarEstado();
      history.replaceState(null, "", `/app?caso=${id}`);
      requestAnimationFrame(scrollAlFinal);
    } catch (err) {
      carga.remove();
      Tiza.aviso(err.estado === 404 ? "Esa consulta ya no existe." : err.message, "error");
      modoNuevo();
    }
  }

  /* ---------- Envío de consultas ---------- */
  function cuerpoConsulta(texto) {
    const cuerpo = { usar_rag: estado.permisos.has("rag.usar") && el.usarRag.checked };
    if (texto !== undefined) cuerpo.texto = texto;
    return cuerpo;
  }
  function mensajeDeError(err) {
    if (err.estado === 402) return "Tu suscripción no está activa. Renueva tu plan en «Mi plan» para seguir consultando.";
    if (err.estado === 403 && err.datos?.permisos_faltantes?.includes("rag.usar")) return "La base normativa es del Plan Avanzado.";
    return err.message;
  }

  async function enviarConsulta(texto) {
    texto = texto.trim();
    if (estado.enviando || estado.suspendida || !texto) return;
    estado.enviando = true;
    Tiza.alerta("");
    el.bienvenida.classList.add("oculto");
    el.hilo.classList.remove("oculto");
    el.texto.value = "";
    ajustarAltura();
    const burbuja = nodoUsuario(texto);
    const pensando = nodoPensando();
    el.hilo.append(burbuja, pensando);
    scrollAlFinal();
    Tiza.cargando(el.enviar, true);
    const nuevo = estado.casoId === null;
    try {
      let r;
      if (nuevo) {
        r = await Tiza.api("/api/casos", { metodo: "POST", cuerpo: cuerpoConsulta(texto) });
        estado.casoId = r.caso_id;
        ponerTitulo(texto.split("\n")[0].slice(0, 80), true);
        history.replaceState(null, "", `/app?caso=${r.caso_id}`);
      } else {
        r = await Tiza.api(`/api/casos/${estado.casoId}/mensajes`, { metodo: "POST", cuerpo: cuerpoConsulta(texto) });
      }
      pensando.replaceWith(nodoIA(r.respuesta));
      estado.mensajes += 2;
      marcarUltima();
      actualizarEstado();
      await TizaLateral.recargar();
      TizaLateral.marcarActivo(estado.casoId);
      if (estado.adjunto) await subirAdjunto(estado.adjunto);
    } catch (err) {
      // El servidor hace rollback: la pregunta no quedó guardada. Se ofrece reintentar con el mismo texto.
      pensando.remove();
      const error = nodoError(mensajeDeError(err), err.estado === 402 ? null : () => {
        burbuja.remove(); error.remove(); enviarConsulta(texto);
      });
      burbuja.after(error);
      if (err.estado === 402) error.querySelector(".respuesta").insertAdjacentHTML("beforeend", '<a class="btn btn-chico" href="/planes">Ver planes</a>');
    } finally {
      estado.enviando = false;
      Tiza.cargando(el.enviar, false);
      el.enviar.disabled = !el.texto.value.trim();
      scrollAlFinal();
      el.texto.focus();
    }
  }

  async function regenerar(nodo) {
    if (estado.enviando) return;
    estado.enviando = true;
    const pensando = nodoPensando();
    nodo.replaceWith(pensando);
    try {
      const { respuesta } = await Tiza.api(`/api/casos/${estado.casoId}/regenerar`, { metodo: "POST", cuerpo: cuerpoConsulta() });
      pensando.replaceWith(nodoIA(respuesta));
      marcarUltima();
    } catch (err) {
      pensando.replaceWith(nodo);  // la respuesta anterior se conserva en el servidor
      Tiza.aviso(mensajeDeError(err), "error");
    } finally {
      estado.enviando = false;
    }
  }

  async function valorar(nodo, boton) {
    const valor = boton.classList.contains("marcado") ? 0 : Number(boton.dataset.valor);
    try {
      await Tiza.api(`/api/mensajes/${nodo.dataset.id}/valoracion`, { metodo: "POST", cuerpo: { valor } });
      nodo.querySelectorAll('[data-accion="valorar"]').forEach((b) => {
        const activo = Number(b.dataset.valor) === valor;
        b.classList.toggle("marcado", activo);
        b.setAttribute("aria-pressed", String(activo));
      });
      if (valor) Tiza.aviso("Gracias por tu retroalimentación.");
    } catch (err) { Tiza.aviso(err.message, "error"); }
  }

  el.hilo.addEventListener("click", async (e) => {
    const boton = e.target.closest("[data-accion]");
    if (!boton) return;
    const nodo = boton.closest(".msg-ia");
    switch (boton.dataset.accion) {
      case "copiar":
        await Tiza.copiar(nodo._texto.replace(/^#{1,6}\s+/gm, "").replace(/\*\*/g, ""));
        boton.innerHTML = Tiza.ico("check");
        Tiza.aviso("Respuesta copiada.");
        setTimeout(() => { boton.innerHTML = Tiza.ico("copiar"); }, 1600);
        break;
      case "regenerar": regenerar(nodo); break;
      case "valorar": valorar(nodo, boton); break;
      case "fuentes": {
        const abierto = boton.getAttribute("aria-expanded") === "true";
        boton.setAttribute("aria-expanded", String(!abierto));
        nodo.querySelector(".fuentes").classList.toggle("oculto", abierto);
        break;
      }
    }
  });

  /* ---------- Adjuntos ---------- */
  function pintarPendiente() {
    const a = estado.adjunto;
    el.pendiente.classList.toggle("oculto", !a);
    el.pendiente.innerHTML = a ? `<a href="#" data-quitar title="Quitar adjunto">${Tiza.ico("archivo")}${Tiza.escapar(a.name)} ${Tiza.ico("cerrar", "ico-s")}</a>
      <span>Se adjuntará al enviar la consulta.</span>` : "";
  }
  async function subirAdjunto(archivo) {
    const fd = new FormData();
    fd.append("archivo", archivo);
    try {
      await Tiza.api(`/api/casos/${estado.casoId}/adjuntos`, { metodo: "POST", formulario: fd });
      const caso = await Tiza.api(`/api/casos/${estado.casoId}`);
      pintarSoportes(caso.adjuntos);
      Tiza.aviso(`«${archivo.name}» se guardó cifrado en la consulta.`);
    } catch (err) {
      Tiza.alerta(`No se pudo adjuntar «${archivo.name}»: ${err.message}`);
    } finally {
      estado.adjunto = null;
      pintarPendiente();
    }
  }
  el.adjuntar.addEventListener("click", () => el.archivo.click());
  el.archivo.addEventListener("change", () => {
    const f = el.archivo.files[0];
    el.archivo.value = "";
    if (!f) return;
    if (estado.casoId === null) { estado.adjunto = f; pintarPendiente(); el.texto.focus(); return; }
    subirAdjunto(f);
  });
  el.pendiente.addEventListener("click", (e) => {
    if (e.target.closest("[data-quitar]")) { e.preventDefault(); estado.adjunto = null; pintarPendiente(); }
  });

  /* ---------- Documentos (Plan Avanzado) ---------- */
  el.btnDoc.addEventListener("click", () => {
    $("doc-resultado").classList.add("oculto");
    $("doc-descargar").classList.add("oculto");
    $("doc-copiar").classList.add("oculto");
    el.modalDoc.showModal();
  });
  $("doc-cerrar").addEventListener("click", () => el.modalDoc.close());
  $("doc-generar").addEventListener("click", async () => {
    const boton = $("doc-generar"), salida = $("doc-resultado");
    Tiza.cargando(boton, true, "Generando…");
    try {
      const { documento } = await Tiza.api(`/api/casos/${estado.casoId}/documentos`, {
        metodo: "POST", cuerpo: { tipo: $("tipo-doc").value, indicaciones: $("indicaciones").value } });
      estado.ultimoDoc = documento.contenido;
      salida.textContent = documento.contenido;
      $("doc-descargar").classList.remove("oculto");
      $("doc-copiar").classList.remove("oculto");
    } catch (err) {
      salida.textContent = mensajeDeError(err);
    } finally {
      salida.classList.remove("oculto");
      Tiza.cargando(boton, false);
    }
  });
  $("doc-copiar").addEventListener("click", async () => { await Tiza.copiar(estado.ultimoDoc); Tiza.aviso("Documento copiado."); });
  $("doc-descargar").addEventListener("click", () => {
    const blob = new Blob([estado.ultimoDoc], { type: "text/plain;charset=utf-8" });
    const a = Object.assign(document.createElement("a"), { href: URL.createObjectURL(blob), download: `${$("tipo-doc").value}_consulta${estado.casoId}.txt` });
    a.click();
    URL.revokeObjectURL(a.href);
  });

  /* ---------- Redactor ---------- */
  function ajustarAltura() {
    el.texto.style.height = "auto";
    el.texto.style.height = Math.min(el.texto.scrollHeight, 220) + "px";
    el.enviar.disabled = estado.enviando || !el.texto.value.trim();
  }
  el.form.addEventListener("submit", (e) => { e.preventDefault(); enviarConsulta(el.texto.value); });
  el.texto.addEventListener("input", ajustarAltura);
  el.texto.addEventListener("keydown", (e) => {
    if (e.key === "Enter" && !e.shiftKey && !e.isComposing && Tiza.pref("enviarConEnter", true)) {
      e.preventDefault();
      el.form.requestSubmit();
    }
  });
  if (!Tiza.pref("enviarConEnter", true)) {
    $("pista-teclas").innerHTML = "<kbd>Ctrl</kbd> + <kbd>Enter</kbd> enviar";
    el.texto.addEventListener("keydown", (e) => { if (e.key === "Enter" && (e.ctrlKey || e.metaKey)) { e.preventDefault(); el.form.requestSubmit(); } });
  }
  document.querySelectorAll("[data-sugerencia]").forEach((b) => b.addEventListener("click", () => {
    el.texto.value = b.dataset.sugerencia;
    ajustarAltura();
    el.texto.focus();
    el.texto.setSelectionRange(el.texto.value.length, el.texto.value.length);
  }));

  /* ---------- Cabecera y opciones de la consulta ---------- */
  el.titulo.addEventListener("click", () => { if (estado.casoId !== null) TizaLateral.renombrar(estado.casoId); });
  el.opciones.addEventListener("click", () => Tiza.menu(el.opciones, [
    { texto: "Cambiar título", icono: "editar", accion: () => TizaLateral.renombrar(estado.casoId) },
    ...(estado.permisos.has("documento.generar") ? [{ texto: "Generar documento", icono: "archivo", accion: () => el.btnDoc.click() }] : []),
    { texto: "Nueva consulta", icono: "mas", accion: modoNuevo },
    "-",
    { texto: "Eliminar consulta", icono: "eliminar", peligro: true, accion: () => TizaLateral.eliminar(estado.casoId) },
  ]));

  TizaLateral.onAbrir = abrirCaso;
  TizaLateral.onNuevo = modoNuevo;
  TizaLateral.onRenombrado = (id, titulo) => { if (id === estado.casoId) ponerTitulo(titulo, true); };
  TizaLateral.onEliminado = (id) => { if (id === estado.casoId) modoNuevo(); };

  /* ---------- Arranque ---------- */
  (async () => {
    try {
      const yo = await TizaLateral.yo;
      estado.permisos = new Set(yo.permisos);
      if (yo.suspendida) {
        estado.suspendida = true;
        el.texto.disabled = true;
        el.texto.placeholder = "Tu cuenta está suspendida: no puedes hacer consultas nuevas.";
        document.querySelectorAll("[data-sugerencia]").forEach((b) => { b.disabled = true; });
        limpiarAlerta();
      }
    } catch (err) { Tiza.alerta(err.message); }
    if (estado.permisos.has("adjunto.subir")) el.adjuntar.classList.remove("oculto");
    if (estado.permisos.has("rag.usar")) {
      el.ragCtl.classList.remove("oculto");
      el.usarRag.checked = Tiza.pref("ragPorDefecto", true);
    }
    if (estado.permisos.has("documento.generar")) {
      el.btnDoc.classList.remove("oculto");
      Tiza.api("/api/tipos-documento").then(({ tipos }) => {
        $("tipo-doc").innerHTML = Object.entries(tipos).map(([k, v]) => `<option value="${k}">${Tiza.escapar(v)}</option>`).join("");
      }).catch(() => el.btnDoc.classList.add("oculto"));
    }
    const pedido = Number(new URLSearchParams(location.search).get("caso"));
    if (pedido) abrirCaso(pedido);
    else modoNuevo();
  })();
})();
