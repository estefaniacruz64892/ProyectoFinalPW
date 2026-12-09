/* Utilidades compartidas: cliente HTTP JSON, componentes (avisos, modales, menús), formato y preferencias. */
const Tiza = {
  /* ---------- HTTP ---------- */
  async api(url, { metodo = "GET", cuerpo, formulario } = {}) {
    const opciones = { method: metodo, credentials: "same-origin", headers: {} };
    if (formulario) opciones.body = formulario;
    else if (cuerpo !== undefined) {
      opciones.headers["Content-Type"] = "application/json";
      opciones.body = JSON.stringify(cuerpo);
    }
    if (!["GET", "HEAD"].includes(String(metodo).toUpperCase())) {
      const cabecera = document.querySelector('meta[name="csrf-header"]')?.content;
      const token = document.querySelector('meta[name="csrf-token"]')?.content;
      if (cabecera && token) opciones.headers[cabecera] = token;
    }
    let resp;
    try {
      resp = await fetch(url, opciones);
    } catch {
      throw Object.assign(new Error("No hay conexión con el servidor. Revisa tu internet e intenta de nuevo."), { estado: 0 });
    }
    const datos = await resp.json().catch(() => ({}));
    if (resp.status === 401 && !url.startsWith("/api/auth/")) {
      location.href = "/login?siguiente=" + encodeURIComponent(location.pathname + location.search);
    }
    if (!resp.ok) throw Object.assign(new Error(datos.error || "Ocurrió un error inesperado."), { estado: resp.status, datos });
    return datos;
  },

  /* ---------- Correo: errores de escritura (misma lógica que SugerenciaCorreo.java) ---------- */
  CORREO_VALIDO: /^[\x21-\x3F\x41-\x7E]+@[\x21-\x3F\x41-\x7E]+\.[\x21-\x3F\x41-\x7E]+$/,
  correoValido(v) { const e = String(v || "").trim(); return e.length <= 254 && Tiza.CORREO_VALIDO.test(e); },
  sugerirCorreo(correo) {
    const CONOCIDOS = ["gmail.com", "hotmail.com", "hotmail.es", "outlook.com", "outlook.es", "live.com",
      "yahoo.com", "yahoo.es", "icloud.com", "msn.com", "protonmail.com", "proton.me"];
    const EXENTOS = ["me.com", "mac.com", "aol.com", "gmx.com", "mail.com", "zoho.com", "pm.me", "hey.com"];
    const INVENTADOS = ["con", "cmo", "comm", "coom", "vom", "xom", "ocm", "co.m"];
    const AMBIGUOS = ["co", "cm", "om"];
    const distancia = (a, b) => {
      const d = Array.from({ length: a.length + 1 }, (_, i) => [i, ...Array(b.length).fill(0)]);
      for (let j = 0; j <= b.length; j++) d[0][j] = j;
      for (let i = 1; i <= a.length; i++) for (let j = 1; j <= b.length; j++) {
        let m = Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1));
        if (i > 1 && j > 1 && a[i - 1] === b[j - 2] && a[i - 2] === b[j - 1]) m = Math.min(m, d[i - 2][j - 2] + 1);
        d[i][j] = m;
      }
      return d[a.length][b.length];
    };
    const masCercano = (dom) => {
      if (dom.length < 5) return null;
      let mejor = null, mejorD = 3;
      for (const c of CONOCIDOS) { const x = distancia(dom, c); if (x < mejorD) { mejor = c; mejorD = x; } }
      return mejor;
    };
    const corregirFinal = (dom) => {
      for (const f of [...INVENTADOS, ...AMBIGUOS]) if (dom.endsWith("." + f)) return dom.slice(0, dom.length - f.length) + "com";
      return null;
    };
    const sugerido = (dom) => {
      if (CONOCIDOS.includes(dom) || EXENTOS.includes(dom)) return null;
      const corregido = corregirFinal(dom);
      if (corregido) {
        if (CONOCIDOS.includes(corregido)) return corregido;
        const cercano = masCercano(corregido);
        if (cercano) return cercano;
        return INVENTADOS.some((f) => dom.endsWith("." + f)) ? corregido : null;
      }
      const punto = dom.indexOf(".");
      const nombre = punto < 0 ? dom : dom.slice(0, punto);
      if (CONOCIDOS.some((c) => c.startsWith(nombre + "."))) return null;
      return masCercano(dom);
    };
    const e = String(correo || "").trim().toLowerCase();
    const arroba = e.lastIndexOf("@");
    if (arroba <= 0 || arroba === e.length - 1) return null;
    const dom = sugerido(e.slice(arroba + 1));
    return dom && dom !== e.slice(arroba + 1) ? e.slice(0, arroba + 1) + dom : null;
  },
  /* Vigila un campo de correo: al salir de él (y cuando el servidor lo pide) muestra en `caja`
     "¿Quisiste decir ...?" con dos botones. `estado.confirmado` pasa a true si la persona insiste. */
  vigilarCorreo(input, caja) {
    const estado = { confirmado: false };
    const ocultar = () => { caja.replaceChildren(); caja.classList.add("oculto"); delete caja.dataset.sugerido; };
    estado.mostrar = (sugerido) => {
      if (caja.dataset.sugerido === sugerido) return;
      caja.replaceChildren();
      const texto = document.createElement("span");
      texto.append("¿Quisiste decir ");
      const fuerte = document.createElement("strong");
      fuerte.textContent = sugerido;
      texto.append(fuerte, "?");
      const si = document.createElement("button");
      si.type = "button"; si.className = "btn btn-chico"; si.textContent = "Sí, corregir";
      const no = document.createElement("button");
      no.type = "button"; no.className = "btn btn-secundario btn-chico"; no.textContent = "No, mi correo está bien";
      si.addEventListener("click", () => {
        input.value = sugerido;
        input.dispatchEvent(new Event("input", { bubbles: true }));
        input.focus();
      });
      no.addEventListener("click", () => { estado.confirmado = true; ocultar(); });
      caja.append(texto, si, no);
      caja.dataset.sugerido = sugerido;
      caja.classList.remove("oculto");
    };
    estado.ocultar = ocultar;
    input.addEventListener("input", () => { estado.confirmado = false; ocultar(); });
    input.addEventListener("blur", () => {
      if (estado.confirmado) return;
      const s = Tiza.sugerirCorreo(input.value);
      if (s) estado.mostrar(s); else ocultar();
    });
    return estado;
  },

  /* ---------- Texto y formato ---------- */
  escapar(t) {
    return String(t ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c]);
  },
  ico(nombre, clase = "") {
    return `<svg class="ico ${clase}" aria-hidden="true" focusable="false"><use href="#i-${nombre}"/></svg>`;
  },
  iniciales(nombre) {
    return String(nombre || "?").trim().split(/\s+/).slice(0, 2).map((p) => p[0]).join("").toUpperCase();
  },
  /* Fechas del servidor: texto UTC "YYYY-MM-DD HH:MM:SS" (o ISO). */
  fecha(valor) {
    if (!valor) return new Date();
    const d = new Date(valor.includes("T") ? valor : valor.replace(" ", "T") + "Z");
    return isNaN(d) ? new Date() : d;
  },
  hora(valor) {
    return Tiza.fecha(valor).toLocaleTimeString("es-CO", { hour: "numeric", minute: "2-digit", hour12: true });
  },
  fechaCorta(valor) {
    const d = Tiza.fecha(valor);
    const hoy = new Date();
    if (d.toDateString() === hoy.toDateString()) return Tiza.hora(valor);
    return d.toLocaleDateString("es-CO", { day: "numeric", month: "short", year: d.getFullYear() === hoy.getFullYear() ? undefined : "numeric" });
  },
  grupoFecha(valor) {
    const d = Tiza.fecha(valor);
    const inicioHoy = new Date(); inicioHoy.setHours(0, 0, 0, 0);
    const dias = Math.floor((inicioHoy - new Date(d.getFullYear(), d.getMonth(), d.getDate())) / 864e5);
    if (dias <= 0) return "Hoy";
    if (dias === 1) return "Ayer";
    if (dias <= 7) return "Últimos 7 días";
    return "Anteriores";
  },
  agrupar(casos) {
    const orden = ["Hoy", "Ayer", "Últimos 7 días", "Anteriores"];
    const grupos = new Map(orden.map((g) => [g, []]));
    casos.forEach((c) => grupos.get(Tiza.grupoFecha(c.actualizado || c.creado)).push(c));
    return [...grupos].filter(([, lista]) => lista.length);
  },
  normalizar(t) {
    return String(t || "").toLowerCase().normalize("NFD").replace(/[̀-ͯ]/g, "");
  },

  /* Markdown mínimo y seguro (escapa primero). Divide la respuesta en bloques por encabezados "## ". */
  inline(l) {
    return l.replace(/\*\*(.+?)\*\*/g, "<strong>$1</strong>").replace(/(^|\s)_(.+?)_(?=\s|$|[.,;:])/g, "$1<em>$2</em>")
      .replace(/(^|[\s(])\*([^*\s](?:[^*]*?[^*\s])?)\*(?=[\s.,;:)!?]|$)/g, "$1<em>$2</em>")
      .replace(/`(.+?)`/g, "<code>$1</code>");
  },
  markdown(texto) {
    const lineas = Tiza.escapar(texto).split("\n");
    let html = "", lista = null;
    const cerrar = () => { if (lista) { html += `</${lista}>`; lista = null; } };
    for (const cruda of lineas) {
      const l = Tiza.inline(cruda);
      const ul = l.match(/^\s*[-*•]\s+(.*)/), ol = l.match(/^\s*\d+[.)]\s+(.*)/), h = l.match(/^#{3,6}\s+(.*)/);
      if (ul || ol) {
        const tipo = ul ? "ul" : "ol";
        if (lista !== tipo) { cerrar(); html += `<${tipo}>`; lista = tipo; }
        html += `<li>${(ul || ol)[1]}</li>`;
      } else {
        cerrar();
        if (h) html += `<h4>${h[1]}</h4>`;
        else if (/^\s*([-*_])(\s*\1){2,}\s*$/.test(cruda)) continue; // separador "---": el bloque ya separa
        else if (l.trim()) html += `<p>${l}</p>`;
      }
    }
    cerrar();
    return html;
  },
  respuestaEstructurada(texto) {
    const partes = String(texto || "").split(/^#{1,2}\s+(.+)$/m);
    const bloques = [];
    if (partes[0].trim()) bloques.push({ titulo: "", cuerpo: partes[0] });
    for (let i = 1; i < partes.length; i += 2) bloques.push({ titulo: partes[i].trim(), cuerpo: partes[i + 1] || "" });
    return bloques.map(({ titulo, cuerpo }) => {
      const directa = /respuesta directa/i.test(titulo);
      const cabeza = titulo ? `<h3 class="bloque-titulo">${Tiza.escapar(titulo)}</h3>` : "";
      return `<section class="bloque${directa ? " directa" : ""}">${cabeza}${Tiza.markdown(cuerpo.trim())}</section>`;
    }).join("");
  },

  /* ---------- Alertas en línea y avisos flotantes ---------- */
  alerta(texto, tipo = "error", id = "alerta") {
    const el = document.getElementById(id);
    if (!el) return;
    el.className = `alerta ${tipo}` + (texto ? "" : " oculto");
    el.innerHTML = texto ? `${Tiza.ico(tipo === "ok" ? "check-circulo" : "alerta")}<span>${Tiza.escapar(texto)}</span>` : "";
  },
  aviso(texto, tipo = "ok") {
    const zona = document.getElementById("avisos");
    if (!zona) return;
    const el = document.createElement("div");
    el.className = `aviso ${tipo}`;
    el.innerHTML = `${Tiza.ico(tipo === "ok" ? "check-circulo" : "alerta")}<span>${Tiza.escapar(texto)}</span>`;
    zona.appendChild(el);
    setTimeout(() => el.remove(), 3200);
  },

  /* ---------- Ventanas modales (<dialog>) ---------- */
  dialogo({ titulo, texto = "", campo = null, confirmar = "Aceptar", peligro = false }) {
    return new Promise((resolver) => {
      const d = document.createElement("dialog");
      d.className = "modal";
      d.innerHTML = `<form method="dialog">
        <div class="modal-cuerpo"><h2>${Tiza.escapar(titulo)}</h2>${texto ? `<p>${Tiza.escapar(texto)}</p>` : ""}
          ${campo ? `<div class="campo" style="margin:1rem 0 0"><label for="dlg-campo">${Tiza.escapar(campo.etiqueta)}</label>
            <input id="dlg-campo" maxlength="${campo.max || 120}" value="${Tiza.escapar(campo.valor || "")}" required>
            <span class="err" id="dlg-err"></span></div>` : ""}</div>
        <div class="modal-acciones"><button class="btn btn-secundario" value="cancelar" formnovalidate>Cancelar</button>
          <button class="btn ${peligro ? "btn-peligro" : ""}" value="ok">${Tiza.escapar(confirmar)}</button></div></form>`;
      document.body.appendChild(d);
      const input = d.querySelector("#dlg-campo");
      d.querySelector("form").addEventListener("submit", (e) => {
        if (e.submitter?.value === "ok" && input && !input.value.trim()) {
          e.preventDefault();
          d.querySelector("#dlg-err").textContent = "Este campo no puede quedar vacío.";
        }
      });
      d.addEventListener("close", () => {
        const ok = d.returnValue === "ok";
        resolver(ok ? (input ? input.value.trim() : true) : null);
        d.remove();
      });
      d.showModal();
      if (input) { input.focus(); input.select(); }
    });
  },
  confirmar(opciones) { return Tiza.dialogo(opciones); },

  /* ---------- Menús contextuales ---------- */
  menu(ancla, items) {
    Tiza.cerrarMenu();
    const m = document.createElement("div");
    m.className = "menu";
    m.setAttribute("role", "menu");
    m.innerHTML = items.map((it, i) => it === "-" ? "<hr>" : it.cabecera
      ? `<div class="menu-cabecera">${it.cabecera}</div>`
      : it.href ? `<a role="menuitem" href="${it.href}" ${it.salir ? "data-salir" : ""} class="${it.peligro ? "peligro" : ""}">${Tiza.ico(it.icono)}${Tiza.escapar(it.texto)}</a>`
      : `<button role="menuitem" type="button" data-i="${i}" class="${it.peligro ? "peligro" : ""}">${Tiza.ico(it.icono)}${Tiza.escapar(it.texto)}</button>`).join("");
    document.body.appendChild(m);
    const r = ancla.getBoundingClientRect();
    const alto = m.offsetHeight, ancho = m.offsetWidth;
    const arriba = r.bottom + alto + 8 > innerHeight;
    m.style.top = `${Math.max(8, arriba ? r.top - alto - 6 : r.bottom + 6)}px`;
    m.style.left = `${Math.min(Math.max(8, r.right - ancho), innerWidth - ancho - 8)}px`;
    ancla.setAttribute("aria-expanded", "true");
    Tiza._menu = { m, ancla };
    m.addEventListener("click", (e) => {
      const b = e.target.closest("button[data-i]");
      if (b) { Tiza.cerrarMenu(); items[Number(b.dataset.i)].accion?.(); }
    });
    (m.querySelector("button, a") || m).focus?.();
  },
  cerrarMenu() {
    if (!Tiza._menu) return;
    Tiza._menu.ancla.setAttribute("aria-expanded", "false");
    Tiza._menu.m.remove();
    Tiza._menu = null;
  },

  /* ---------- Portapapeles ---------- */
  async copiar(texto) {
    try {
      await navigator.clipboard.writeText(texto);
    } catch {
      const t = Object.assign(document.createElement("textarea"), { value: texto });
      document.body.appendChild(t); t.select(); document.execCommand("copy"); t.remove();
    }
  },

  /* ---------- Preferencias del navegador ---------- */
  pref(clave, defecto) {
    try { const v = localStorage.getItem("tiza." + clave); return v === null ? defecto : JSON.parse(v); } catch { return defecto; }
  },
  guardarPref(clave, valor) {
    try { localStorage.setItem("tiza." + clave, JSON.stringify(valor)); } catch { /* modo privado: se ignora */ }
  },

  /* ---------- Botón con estado de carga ---------- */
  cargando(boton, activo, texto) {
    if (activo) {
      boton.dataset.original = boton.innerHTML;
      boton.disabled = true;
      boton.innerHTML = `<span class="spinner"></span>${texto ? `<span>${Tiza.escapar(texto)}</span>` : ""}`;
    } else if (boton.dataset.original !== undefined) {
      boton.disabled = false;
      boton.innerHTML = boton.dataset.original;
      delete boton.dataset.original;
    }
  },
};

/* Cierre de menús: clic fuera, Escape, scroll o cambio de tamaño. */
document.addEventListener("click", (e) => {
  if (Tiza._menu && !Tiza._menu.m.contains(e.target) && !Tiza._menu.ancla.contains(e.target)) Tiza.cerrarMenu();
});
document.addEventListener("keydown", (e) => { if (e.key === "Escape") Tiza.cerrarMenu(); });
addEventListener("resize", () => Tiza.cerrarMenu());

/* Cerrar sesión desde cualquier elemento con data-salir. */
document.addEventListener("click", async (e) => {
  const salir = e.target.closest("[data-salir]");
  if (!salir) return;
  e.preventDefault();
  const r = await Tiza.api("/api/auth/logout", { metodo: "POST" }).catch(() => ({}));
  location.href = r.siguiente || "/login";
});

/* Mostrar / ocultar contraseña en cualquier campo con [data-ver]. */
document.addEventListener("click", (e) => {
  const b = e.target.closest("[data-ver]");
  if (!b) return;
  const input = document.getElementById(b.dataset.ver);
  const visible = input.type === "text";
  input.type = visible ? "password" : "text";
  b.setAttribute("aria-label", visible ? "Mostrar contraseña" : "Ocultar contraseña");
  b.innerHTML = Tiza.ico(visible ? "ojo" : "ojo-no");
});
