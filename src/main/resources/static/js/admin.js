/* Panel de administración: usuarios, matriz RBAC, planes y eventos de seguridad. */
(() => {
  const panel = document.getElementById("panel");
  const e = Tiza.escapar;
  const cop = (n) => "$" + Number(n).toLocaleString("es-CO");
  const ALERTAS = ["login.fallido", "login.bloqueado", "acceso.denegado", "webhook.rechazado"];

  async function kpis() {
    const r = await Tiza.api("/api/admin/resumen");
    const items = [["Usuarios", r.usuarios], ["Suscritos activos", r.suscritos], ["Ingresos", cop(r.ingresos_cop)],
                   ["Consultas", r.consultas], ["Alertas 24 h", r.alertas_24h]];
    document.getElementById("kpis").innerHTML = items.map(([l, v]) => `<div class="kpi"><div class="v">${e(v)}</div><div class="l">${l}</div></div>`).join("");
  }

  /* Formulario accesible (<dialog>) para activar o extender el plan de un usuario. */
  function formularioPlan(planes, nombre) {
    return new Promise((resolver) => {
      const d = document.createElement("dialog");
      d.className = "modal";
      d.setAttribute("aria-labelledby", "plan-titulo");
      d.innerHTML = `<form method="dialog">
        <div class="modal-cuerpo"><h2 id="plan-titulo">Activar plan</h2>
          <p>Para ${e(nombre)}. Si ya tiene ese plan vigente, se extiende desde su vencimiento; si tiene otro plan, este lo reemplaza desde hoy.</p>
          <div class="campo" style="margin:1rem 0 0"><label for="plan-codigo">Plan</label>
            <select id="plan-codigo" required>${planes.map((p) => `<option value="${e(p.codigo)}">${e(p.nombre)}</option>`).join("")}</select></div>
          <div class="campo" style="margin:1rem 0 0"><label for="plan-meses">Meses (1 a 12)</label>
            <input id="plan-meses" type="number" min="1" max="12" step="1" value="1" required></div>
          <div class="campo" style="margin:1rem 0 0"><label for="plan-nota">Nota (opcional)</label>
            <input id="plan-nota" type="text" maxlength="200" placeholder="Ej.: transferencia del 8 de diciembre"></div>
          <span class="err" id="plan-err" role="alert"></span></div>
        <div class="modal-acciones"><button class="btn btn-secundario" value="cancelar" formnovalidate>Cancelar</button>
          <button class="btn" value="ok">Continuar</button></div></form>`;
      document.body.appendChild(d);
      const meses = d.querySelector("#plan-meses");
      d.querySelector("form").addEventListener("submit", (ev) => {
        const n = Number(meses.value);
        if (ev.submitter?.value === "ok" && !(Number.isInteger(n) && n >= 1 && n <= 12)) {
          ev.preventDefault();
          d.querySelector("#plan-err").textContent = "Los meses deben ser un entero entre 1 y 12.";
        }
      });
      d.addEventListener("close", () => {
        const ok = d.returnValue === "ok";
        const nota = d.querySelector("#plan-nota").value.trim();
        const res = ok ? { plan: d.querySelector("#plan-codigo").value, nombrePlan: d.querySelector("#plan-codigo").selectedOptions[0].textContent,
          meses: Number(meses.value), nota } : null;
        d.remove();
        resolver(res);
      });
      d.showModal();
      d.querySelector("#plan-codigo").focus();
    });
  }

  async function activarPlan(tr) {
    const nombre = tr.firstElementChild.textContent;
    const { planes } = await Tiza.api("/api/admin/planes");
    const activos = planes.filter((p) => p.activo);
    if (!activos.length) { Tiza.alerta("No hay planes activos."); return; }
    const datos = await formularioPlan(activos, nombre);
    if (!datos) return;
    const confirmado = await Tiza.confirmar({ titulo: `¿Activar ${datos.nombrePlan} por ${datos.meses} ${datos.meses === 1 ? "mes" : "meses"} a ${nombre}?`,
      texto: "Quedará registrado en la auditoría con tu usuario.", confirmar: "Activar plan" });
    if (!confirmado) return;
    const cuerpo = { plan: datos.plan, meses: datos.meses };
    if (datos.nota) cuerpo.nota = datos.nota;
    const r = await Tiza.api(`/api/admin/usuarios/${tr.dataset.id}/suscripcion`, { metodo: "POST", cuerpo });
    Tiza.alerta(`Plan activo hasta el ${new Date(r.vence_en).toLocaleDateString("es-CO")}.`, "ok");
    await vistas.usuarios(); kpis();
  }

  const vistas = {
    async usuarios() {
      const { usuarios } = await Tiza.api("/api/admin/usuarios");
      panel.innerHTML = `<table><thead><tr><th>Nombre</th><th>Correo</th><th>Institución</th><th>Rol</th><th>Estado</th><th>Vence</th><th></th></tr></thead><tbody>
        ${usuarios.map((u) => `<tr data-id="${u.id}"><td>${e(u.nombre)}</td><td>${e(u.email)}</td><td>${e(u.institucion)}</td>
          <td>${e(u.rol)}</td><td><span class="chip ${u.estado}">${e(u.estado)}</span></td>
          <td>${u.suscripcion_fin ? new Date(u.suscripcion_fin).toLocaleDateString("es-CO") : "—"}</td>
          <td>${u.rol === "admin" ? "" : `<button class="btn btn-chico ${u.estado === "activo" ? "btn-peligro" : ""}" data-estado="${u.estado === "activo" ? "suspendido" : "activo"}">
            ${u.estado === "activo" ? "Suspender" : "Reactivar"}</button>
            ${u.estado === "activo" ? `<button class="btn btn-chico btn-secundario" data-activar-plan>Activar plan</button>` : ""}
            ${u.suscripcion_fin ? `<button class="btn btn-chico btn-secundario" data-cancelar-plan>Cancelar plan</button>` : ""}`}</td></tr>`).join("")}</tbody></table>`;
    },
    async permisos() {
      const { roles, permisos, matriz } = await Tiza.api("/api/admin/permisos");
      panel.innerHTML = `<table><thead><tr><th>Permiso</th>${roles.map((r) => `<th class="centro">${e(r)}</th>`).join("")}</tr></thead><tbody>
        ${Object.entries(permisos).map(([p, desc]) => `<tr><td>${e(desc)}<br><small style="color:var(--texto-3)">${e(p)}</small></td>
          ${roles.map((r) => `<td class="centro"><input type="checkbox" data-rol="${r}" data-permiso="${p}" ${matriz[r].includes(p) ? "checked" : ""}
            ${r === "admin" && p.startsWith("admin.") ? "disabled" : ""}></td>`).join("")}</tr>`).join("")}
        </tbody></table><div style="margin-top:1rem;text-align:right"><button class="btn" id="guardar-matriz">Guardar matriz</button></div>`;
    },
    async planes() {
      const { planes } = await Tiza.api("/api/admin/planes");
      panel.innerHTML = `<table><thead><tr><th>Código</th><th>Nombre</th><th>Precio COP/mes</th><th>Descripción</th><th class="centro">Activo</th><th></th></tr></thead><tbody>
        ${planes.map((p) => `<tr data-codigo="${e(p.codigo)}"><td>${e(p.codigo)}</td><td><input type="text" name="nombre" value="${e(p.nombre)}"></td>
          <td><input type="number" name="precio_cop" min="0" step="1000" value="${p.precio_cop}"></td>
          <td><input type="text" name="descripcion" value="${e(p.descripcion)}"></td>
          <td class="centro"><input type="checkbox" name="activo" ${p.activo ? "checked" : ""}></td>
          <td><button class="btn btn-chico" data-guardar-plan>Guardar</button></td></tr>`).join("")}</tbody></table>`;
    },
    async eventos() {
      const { eventos } = await Tiza.api("/api/admin/eventos");
      panel.innerHTML = `<table><thead><tr><th>Fecha (UTC)</th><th>Tipo</th><th>Usuario</th><th>Correo</th><th>IP</th><th>Detalle</th></tr></thead><tbody>
        ${eventos.map((v) => `<tr><td>${e(v.creado)}</td><td><span class="chip ${ALERTAS.includes(v.tipo) ? "alerta-ev" : ""}">${e(v.tipo)}</span></td>
          <td>${e(v.usuario_id ?? "")}</td><td>${e(v.email ?? "")}</td><td>${e(v.ip ?? "")}</td><td>${e(v.detalle)}</td></tr>`).join("")}</tbody></table>`;
    },
  };

  async function mostrar(tab) {
    document.querySelectorAll("#pestanas button").forEach((b) => b.classList.toggle("activa", b.dataset.tab === tab));
    panel.innerHTML = "Cargando…";
    try { await vistas[tab](); } catch (err) { panel.textContent = err.message; }
  }

  document.getElementById("pestanas").addEventListener("click", (ev) => {
    const b = ev.target.closest("button[data-tab]");
    if (b) { Tiza.alerta(""); mostrar(b.dataset.tab); }
  });

  panel.addEventListener("click", async (ev) => {
    try {
      const btnEstado = ev.target.closest("[data-estado]");
      if (btnEstado) {
        const id = btnEstado.closest("tr").dataset.id;
        await Tiza.api(`/api/admin/usuarios/${id}`, { metodo: "PATCH", cuerpo: { estado: btnEstado.dataset.estado } });
        Tiza.alerta("Usuario actualizado.", "ok");
        await vistas.usuarios(); kpis();
      }
      const btnActivar = ev.target.closest("[data-activar-plan]");
      if (btnActivar) await activarPlan(btnActivar.closest("tr"));
      const btnCancelar = ev.target.closest("[data-cancelar-plan]");
      if (btnCancelar) {
        const tr = btnCancelar.closest("tr");
        const nombre = tr.firstElementChild.textContent;
        const ok = await Tiza.confirmar({ titulo: `¿Cancelar el plan de ${nombre}?`,
          texto: "Perderá el acceso a las consultas de inmediato.", confirmar: "Cancelar plan", peligro: true });
        if (ok) {
          await Tiza.api(`/api/admin/usuarios/${tr.dataset.id}/suscripcion`, { metodo: "DELETE" });
          Tiza.alerta("Plan cancelado.", "ok");
          await vistas.usuarios(); kpis();
        }
      }
      if (ev.target.id === "guardar-matriz") {
        const matriz = {};
        panel.querySelectorAll("input[data-rol]").forEach((c) => {
          (matriz[c.dataset.rol] ||= []);
          if (c.checked) matriz[c.dataset.rol].push(c.dataset.permiso);
        });
        await Tiza.api("/api/admin/permisos", { metodo: "PUT", cuerpo: { matriz } });
        Tiza.alerta("Matriz de permisos guardada. Aplica de inmediato.", "ok");
      }
      const btnPlan = ev.target.closest("[data-guardar-plan]");
      if (btnPlan) {
        const tr = btnPlan.closest("tr");
        const campo = (n) => tr.querySelector(`[name="${n}"]`);
        await Tiza.api(`/api/admin/planes/${tr.dataset.codigo}`, { metodo: "PATCH", cuerpo: {
          nombre: campo("nombre").value, descripcion: campo("descripcion").value,
          precio_cop: parseInt(campo("precio_cop").value, 10), activo: campo("activo").checked } });
        Tiza.alerta("Plan actualizado.", "ok");
      }
    } catch (err) { Tiza.alerta(err.message); }
  });

  kpis().catch(() => {});
  mostrar("usuarios");
})();
