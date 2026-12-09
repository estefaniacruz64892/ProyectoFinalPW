/* Si el pago sigue pendiente (el webhook aún no llega), se recarga cada 3 s durante 1 minuto. */
(() => {
  if (!document.querySelector("[data-recargar]")) return;
  const intentos = Number(sessionStorage.getItem("tiza_reintentos") || 0);
  if (intentos >= 20) { sessionStorage.removeItem("tiza_reintentos"); return; }
  setTimeout(() => { sessionStorage.setItem("tiza_reintentos", intentos + 1); location.reload(); }, 3000);
})();
