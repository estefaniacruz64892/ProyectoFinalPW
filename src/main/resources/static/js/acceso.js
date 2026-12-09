/* Pantallas de acceso: validación en vivo, envío y estados de éxito (login, registro y recuperación). */
(() => {
  const REGLAS = {
    // Misma regla que el servidor: ASCII imprimible sin espacios ni arrobas repetidas, hasta 254 caracteres.
    email: (v) => (Tiza.correoValido(v) ? "" : "Escribe un correo válido."),
    nombre: (v) => (v.trim().length >= 2 ? "" : "Escribe tu nombre completo."),
    institucion: (v) => (v.trim().length >= 2 ? "" : "Escribe el nombre de la institución educativa."),
    cargo: (v) => (v.trim().length >= 2 ? "" : "Indica tu cargo o rol en la institución."),
    password: (v) => (v.length < 10 ? "Usa al menos 10 caracteres."
      : !/[A-Za-z]/.test(v) || !/\d/.test(v) ? "Combina letras y números." : ""),
    confirmacion: (v, form) => (v && v === form.querySelector("[data-regla=password]")?.value ? "" : "Las contraseñas no coinciden."),
    terminos: (_v, _f, el) => (el.checked ? "" : "Debes aceptar los términos y la política de privacidad."),
    codigo: (v) => (v.trim() ? "" : "Escribe tu código de recuperación."),
  };

  function campoDe(el) { return el.closest(".campo"); }
  function mostrarError(form, nombre, msg) {
    const err = form.querySelector(`[data-err="${nombre}"]`);
    if (err) err.textContent = msg || "";
    const input = form.querySelector(`[name="${nombre}"]`);
    if (input && campoDe(input)) {
      campoDe(input).classList.toggle("invalido", Boolean(msg));
      input.setAttribute("aria-invalid", msg ? "true" : "false");
    }
  }
  function validar(form, el, final = false) {
    const regla = REGLAS[el.dataset.regla];
    if (!regla) return true;
    const msg = regla(el.value, form, el);
    if (final || el.dataset.tocado) {
      mostrarError(form, el.name, msg);
      campoDe(el)?.classList.toggle("valido", !msg && el.type !== "checkbox" && el.value !== "");
    }
    return !msg;
  }
  function validarTodo(form) {
    let ok = true, primero = null;
    form.querySelectorAll("[data-regla]").forEach((el) => {
      if (!validar(form, el, true)) { ok = false; primero ||= el; }
    });
    primero?.focus();
    return ok;
  }
  function nivelClave(v) {
    let n = 0;
    if (v.length >= 10) n++;
    if (/[A-Za-z]/.test(v) && /\d/.test(v)) n++;
    if (/[A-Z]/.test(v) && /[a-z]/.test(v)) n++;
    if (/[^A-Za-z0-9]/.test(v) || v.length >= 14) n++;
    return v ? Math.max(1, n) : 0;
  }

  /* extra(): datos adicionales del cuerpo; alFallo(err): reacción propia ante un error del servidor. */
  function preparar(form, { url, alExito, extra, alFallo }) {
    form.querySelectorAll("[data-regla]").forEach((el) => {
      el.addEventListener("blur", () => { if (el.value) el.dataset.tocado = "1"; validar(form, el); });
      el.addEventListener("input", () => {
        validar(form, el);
        if (el.dataset.regla === "password") {
          const conf = form.querySelector("[data-regla=confirmacion]");
          if (conf?.dataset.tocado) validar(form, conf);
          const barra = document.getElementById("fortaleza");
          if (barra) barra.dataset.nivel = nivelClave(el.value);
        }
      });
      el.addEventListener("change", () => { if (el.type === "checkbox") { el.dataset.tocado = "1"; validar(form, el); } });
    });
    form.addEventListener("submit", async (e) => {
      e.preventDefault();
      Tiza.alerta("");
      if (!validarTodo(form)) return;
      const boton = form.querySelector("button[type=submit]");
      Tiza.cargando(boton, true);
      const cuerpo = Object.fromEntries(new FormData(form));
      form.querySelectorAll("input[type=checkbox]").forEach((c) => { cuerpo[c.name] = c.checked; });
      if (extra) Object.assign(cuerpo, extra());
      try {
        const datos = await Tiza.api(url, { metodo: "POST", cuerpo });
        alExito(datos, cuerpo);
      } catch (err) {
        Tiza.alerta(err.message);
        for (const [campo, msg] of Object.entries(err.datos?.campos || {})) mostrarError(form, campo, msg);
        alFallo?.(err);
        Tiza.cargando(boton, false);
      }
    });
  }

  function destinoSeguro(pedido, porDefecto) {
    return pedido && pedido.startsWith("/") && !pedido.startsWith("//") ? pedido : porDefecto;
  }
  function mostrarExito() {
    document.getElementById("paso-formulario").classList.add("oculto");
    const exito = document.getElementById("paso-exito");
    exito.classList.remove("oculto");
    exito.focus();
  }

  /* Código de recuperación: se muestra una sola vez, con textContent, y se borra del DOM al salir de la página.
     "Continuar" no navega hasta que la persona confirma que lo guardó. */
  function mostrarCodigo(codigo) {
    const salida = document.getElementById("codigo-recuperacion");
    const casilla = document.getElementById("codigo-guardado");
    const continuar = document.getElementById("btn-continuar");
    salida.textContent = codigo || "";
    continuar.setAttribute("aria-disabled", "true");
    casilla.checked = false;
    casilla.addEventListener("change", () => continuar.setAttribute("aria-disabled", casilla.checked ? "false" : "true"));
    continuar.addEventListener("click", (e) => {
      if (continuar.getAttribute("aria-disabled") === "true") {
        e.preventDefault();
        Tiza.aviso("Marca la casilla «Guardé mi código» para continuar.", "error");
      }
    });
    document.getElementById("btn-copiar-codigo").addEventListener("click", async () => {
      await Tiza.copiar(salida.textContent);
      Tiza.aviso("Código copiado.");
    });
    addEventListener("pagehide", () => { salida.textContent = ""; salida.remove(); });
  }

  const login = document.getElementById("form-login");
  if (login) {
    // En el login solo se valida que los campos no estén vacíos (no se revelan reglas de la contraseña).
    login.querySelector("#email").dataset.regla = "email";
    REGLAS.requerida = (v) => (v ? "" : "Escribe tu contraseña.");
    login.querySelector("#password").dataset.regla = "requerida";
    preparar(login, { url: "/api/auth/login",
      alExito: (d) => { location.href = destinoSeguro(login.dataset.siguiente, d.siguiente || "/app"); } });
  }

  const registro = document.getElementById("form-registro");
  if (registro) {
    const correo = Tiza.vigilarCorreo(registro.querySelector("#email"), document.getElementById("sugerencia-email"));
    preparar(registro, {
      url: "/api/auth/registro",
      extra: () => ({ correo_confirmado: correo.confirmado }),
      alFallo: (err) => {
        // El servidor detectó un posible error de escritura: se muestra la pregunta con sus botones.
        if (err.datos?.sugerencia) { mostrarError(registro, "email", ""); correo.mostrar(err.datos.sugerencia); }
      },
      alExito: (d, enviado) => {
        document.getElementById("btn-continuar").href = destinoSeguro(d.siguiente, "/planes");
        document.getElementById("registro-correo").textContent = enviado.email.trim();
        mostrarCodigo(d.codigo_recuperacion);
        registro.reset();
        mostrarExito();
      } });
  }

  /* Recuperación por correo: pedir el enlace (siempre se muestra el mismo mensaje). */
  const solicitar = document.getElementById("form-solicitar");
  if (solicitar) {
    preparar(solicitar, { url: "/api/auth/recuperar/solicitar", alExito: (d) => {
      document.getElementById("mensaje-enlace").textContent = d.mensaje || "";
      document.getElementById("paso-formulario").classList.add("oculto");
      const enviado = document.getElementById("paso-enviado");
      enviado.classList.remove("oculto");
      enviado.focus();
    } });
  }

  /* Contraseña nueva con el enlace del correo: el token viaja en el fragmento (#t=...), nunca en la ruta. */
  const nueva = document.getElementById("form-nueva");
  if (nueva) {
    const token = new URLSearchParams(location.hash.slice(1)).get("t") || "";
    history.replaceState(null, "", location.pathname);
    if (!token) {
      Tiza.alerta("El enlace no es válido o ya venció. Pide uno nuevo desde «Olvidé mi contraseña».");
      nueva.querySelector("button[type=submit]").disabled = true;
    }
    preparar(nueva, { url: "/api/auth/recuperar/correo", extra: () => ({ token }),
      alExito: () => { nueva.reset(); mostrarExito(); } });
  }

  /* Confirmación del correo: lee el token del fragmento y lo envía por POST. */
  const verificacion = document.getElementById("verificacion");
  if (verificacion) {
    const token = new URLSearchParams(location.hash.slice(1)).get("t") || "";
    history.replaceState(null, "", location.pathname);
    const mostrar = (id) => {
      ["verificar-cargando", "verificar-ok", "verificar-error"].forEach((x) => document.getElementById(x).classList.toggle("oculto", x !== id));
      document.getElementById(id).focus();
    };
    (token ? Tiza.api("/api/auth/verificar", { metodo: "POST", cuerpo: { token } }) : Promise.reject(new Error("sin token")))
      .then(() => mostrar("verificar-ok"), () => mostrar("verificar-error"));
  }

  const recuperar = document.getElementById("form-recuperar");
  if (recuperar) {
    preparar(recuperar, { url: "/api/auth/recuperar", alExito: (d) => {
      document.getElementById("btn-continuar").href = destinoSeguro(d.siguiente, "/login");
      mostrarCodigo(d.codigo_recuperacion);
      recuperar.reset();
      mostrarExito();
    } });
  }
})();
