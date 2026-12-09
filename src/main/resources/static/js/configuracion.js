/* Perfil y configuración: datos de la cuenta, plan, contraseña, código de recuperación, preferencias y navegación por secciones. */
(() => {
  const $ = (id) => document.getElementById(id);

  function errores(form, campos = {}) {
    form.querySelectorAll("[data-err]").forEach((e) => { e.textContent = ""; e.closest(".campo")?.classList.remove("invalido"); });
    for (const [campo, msg] of Object.entries(campos)) {
      const e = form.querySelector(`[data-err="${campo}"]`);
      if (e) { e.textContent = msg; e.closest(".campo")?.classList.add("invalido"); }
    }
  }

  /* Perfil */
  const perfil = $("form-perfil-ajustes");
  perfil.addEventListener("submit", async (e) => {
    e.preventDefault();
    const boton = perfil.querySelector("button[type=submit]");
    errores(perfil);
    Tiza.alerta("", "error", "alerta-perfil");
    const cuerpo = { nombre: $("p-nombre").value.trim(), institucion: $("p-institucion").value.trim(), cargo: $("p-cargo").value.trim() };
    const locales = {};
    if (cuerpo.nombre.length < 2) locales.nombre = "Escribe tu nombre completo.";
    if (cuerpo.institucion.length < 2) locales.institucion = "Escribe el nombre de la institución educativa.";
    if (cuerpo.cargo.length < 2) locales.cargo = "Indica tu cargo o rol en la institución.";
    if (Object.keys(locales).length) { errores(perfil, locales); return; }
    Tiza.cargando(boton, true, "Guardando…");
    try {
      await Tiza.api("/api/auth/perfil", { metodo: "POST", cuerpo });
      const u = $("btn-usuario");
      u.dataset.nombre = cuerpo.nombre;
      u.querySelector(".usuario-datos strong").textContent = cuerpo.nombre;
      Tiza.aviso("Cambios guardados.");
    } catch (err) {
      Tiza.alerta(err.message, "error", "alerta-perfil");
      errores(perfil, err.datos?.campos);
    } finally { Tiza.cargando(boton, false); }
  });

  /* Plan */
  TizaLateral.yo.then((yo) => {
    $("estado-correo").textContent = yo.rol === "admin" ? "" : yo.email_verificado ? "Correo confirmado." : "Correo sin confirmar.";
    if (yo.permisos.includes("rag.usar")) $("pref-rag").classList.remove("oculto");
    if (yo.rol === "admin") {
      $("plan-nombre").textContent = "Cuenta de administración";
      $("plan-detalle").innerHTML = 'Acceso completo. <a href="/admin">Ir al panel de administración</a>';
    } else if (yo.suscripcion) {
      const fin = Tiza.fecha(yo.suscripcion.fin);
      const vigente = fin > new Date();
      $("plan-nombre").textContent = yo.suscripcion.nombre;
      $("plan-detalle").textContent = `${vigente ? "Activo hasta" : "Venció el"} ${fin.toLocaleDateString("es-CO", { day: "numeric", month: "long", year: "numeric" })}`;
    } else {
      $("plan-nombre").textContent = "Sin plan activo";
      $("plan-detalle").textContent = "Activa un plan para empezar a consultar.";
    }
  }).catch(() => { $("plan-nombre").textContent = "No se pudo cargar el plan"; });

  /* Contraseña */
  const pw = $("form-password");
  pw?.addEventListener("submit", async (e) => {
    e.preventDefault();
    const boton = pw.querySelector("button[type=submit]");
    errores(pw);
    Tiza.alerta("", "error", "alerta-password");
    const cuerpo = Object.fromEntries(new FormData(pw));
    const locales = {};
    if (!cuerpo.actual) locales.actual = "Escribe tu contraseña actual.";
    if (cuerpo.nueva.length < 10 || !/[A-Za-z]/.test(cuerpo.nueva) || !/\d/.test(cuerpo.nueva)) locales.nueva = "Usa al menos 10 caracteres, con letras y números.";
    else if (cuerpo.confirmacion !== cuerpo.nueva) locales.confirmacion = "Las contraseñas no coinciden.";
    if (Object.keys(locales).length) { errores(pw, locales); return; }
    Tiza.cargando(boton, true, "Actualizando…");
    try {
      await Tiza.api("/api/auth/password", { metodo: "POST", cuerpo });
      pw.reset();
      Tiza.alerta("Tu contraseña se actualizó correctamente.", "ok", "alerta-password");
    } catch (err) {
      Tiza.alerta(err.message, "error", "alerta-password");
      errores(pw, err.datos?.campos);
    } finally { Tiza.cargando(boton, false); }
  });

  /* Corregir el correo: exige la contraseña actual y deja el correo nuevo pendiente de confirmar. */
  const cor = $("form-correo");
  const vigilado = Tiza.vigilarCorreo($("correo-nuevo"), $("sugerencia-correo-nuevo"));
  cor.addEventListener("submit", async (e) => {
    e.preventDefault();
    const boton = cor.querySelector("button[type=submit]");
    errores(cor);
    Tiza.alerta("", "error", "alerta-correo");
    const cuerpo = { email: $("correo-nuevo").value.trim(), actual: $("correo-actual").value, correo_confirmado: vigilado.confirmado };
    const locales = {};
    if (!Tiza.correoValido(cuerpo.email)) locales.email = "Escribe un correo válido.";
    if (!cuerpo.actual) locales.actual = "Escribe tu contraseña actual.";
    if (Object.keys(locales).length) { errores(cor, locales); return; }
    Tiza.cargando(boton, true, "Guardando…");
    try {
      await Tiza.api("/api/auth/correo", { metodo: "POST", cuerpo });
      cor.reset();
      Tiza.alerta("Listo. Te enviamos un enlace de confirmación al correo nuevo; revisa también el spam.", "ok", "alerta-correo");
      setTimeout(() => location.reload(), 2500);
    } catch (err) {
      Tiza.alerta(err.message, "error", "alerta-correo");
      errores(cor, err.datos?.campos);
      if (err.datos?.sugerencia) { errores(cor, {}); vigilado.mostrar(err.datos.sugerencia); }
    } finally { Tiza.cargando(boton, false); }
  });

  /* Código de recuperación: se emite con la contraseña actual y se muestra una sola vez. */
  const cod = $("form-codigo");
  const ocultarCodigo = () => {
    $("codigo-recuperacion").textContent = "";
    $("codigo-nuevo").classList.add("oculto");
  };
  cod.addEventListener("submit", async (e) => {
    e.preventDefault();
    const boton = cod.querySelector("button[type=submit]");
    errores(cod);
    ocultarCodigo();
    Tiza.alerta("", "error", "alerta-codigo");
    const cuerpo = { actual: $("cod-actual").value };
    if (!cuerpo.actual) { errores(cod, { actual: "Escribe tu contraseña actual." }); return; }
    Tiza.cargando(boton, true, "Generando…");
    try {
      const r = await Tiza.api("/api/auth/codigo", { metodo: "POST", cuerpo });
      cod.reset();
      $("codigo-recuperacion").textContent = r.codigo_recuperacion || "";
      $("codigo-nuevo").classList.remove("oculto");
      Tiza.alerta("Guarda este código ahora: no se volverá a mostrar y reemplaza al anterior.", "ok", "alerta-codigo");
    } catch (err) {
      Tiza.alerta(err.message, "error", "alerta-codigo");
      errores(cod, err.datos?.campos);
    } finally { Tiza.cargando(boton, false); }
  });
  $("btn-copiar-codigo").addEventListener("click", async () => {
    await Tiza.copiar($("codigo-recuperacion").textContent);
    Tiza.aviso("Código copiado.");
  });
  addEventListener("pagehide", ocultarCodigo);

  /* Preferencias (localStorage) */
  document.querySelectorAll("[data-pref]").forEach((c) => {
    c.checked = Tiza.pref(c.dataset.pref, c.dataset.defecto === "true");
    c.addEventListener("change", () => {
      Tiza.guardarPref(c.dataset.pref, c.checked);
      if (c.dataset.pref === "lateralContraido") $("shell").classList.toggle("contraido", c.checked);
      Tiza.aviso("Preferencia guardada.");
    });
  });

  /* Navegación por secciones */
  const contenedor = $("pagina-ajustes");
  const enlaces = [...document.querySelectorAll(".ajustes-nav a")];
  enlaces.forEach((a) => a.addEventListener("click", (e) => {
    e.preventDefault();
    document.querySelector(a.getAttribute("href")).scrollIntoView({ behavior: "smooth", block: "start" });
  }));
  const observador = new IntersectionObserver((entradas) => {
    entradas.filter((x) => x.isIntersecting).forEach((x) =>
      enlaces.forEach((a) => a.classList.toggle("activo", a.getAttribute("href") === `#${x.target.id}`)));
  }, { root: contenedor, rootMargin: "0px 0px -70% 0px" });
  document.querySelectorAll(".ajuste").forEach((s) => observador.observe(s));
})();
