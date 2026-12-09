/* Selección de plan → checkout en la pasarela externa. */
(() => {
  const autenticado = document.currentScript.dataset.autenticado === "si";
  const parametros = new URLSearchParams(location.search);
  if (parametros.get("cancelado")) Tiza.alerta("Cancelaste el pago. Puedes intentarlo de nuevo cuando quieras.");

  document.querySelectorAll("[data-plan]").forEach((boton) => {
    boton.addEventListener("click", async () => {
      const plan = boton.dataset.plan;
      if (!autenticado) { location.href = `/registro?plan=${plan}`; return; }
      boton.disabled = true;
      Tiza.alerta("");
      try {
        const { url } = await Tiza.api("/api/pagos/checkout", { metodo: "POST", cuerpo: { plan } });
        location.href = url;
      } catch (err) {
        Tiza.alerta(err.message);
        boton.disabled = false;
      }
    });
  });
})();
