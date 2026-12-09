/* Sitio público: borde de la cabecera al hacer scroll y menú móvil. */
(() => {
  const cabecera = document.getElementById("cabecera");
  const boton = document.getElementById("btn-menu-movil");
  if (!cabecera) return;
  const marcar = () => cabecera.classList.toggle("con-borde", scrollY > 8);
  addEventListener("scroll", marcar, { passive: true });
  marcar();
  boton?.addEventListener("click", () => {
    const abierta = cabecera.classList.toggle("abierta");
    boton.setAttribute("aria-expanded", String(abierta));
    boton.innerHTML = Tiza.ico(abierta ? "cerrar" : "menu");
  });
  document.getElementById("nav-publica")?.addEventListener("click", (e) => {
    if (e.target.closest("a") && cabecera.classList.contains("abierta")) boton.click();
  });
})();
