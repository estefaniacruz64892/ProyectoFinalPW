# Propuesta de pasarela de pagos

Implementada: integración con el **sandbox de Wompi** (checkout alojado, retorno y webhook firmado). Propuesta no implementada: cobro recurrente y paso a producción. Las rutas son relativas a la raíz del proyecto.

## 1. Arquitectura

```mermaid
flowchart LR
    NAV["Navegador<br/>planes.js"] -->|"POST /api/pagos/checkout {plan}"| PC["PagosControlador"]
    PC --> SP["ServicioPagos"]
    SP -->|"guarda pago pendiente"| DB[("PostgreSQL<br/>pago, evento_pago")]
    SP --> PP{{"PasarelaPago"}}
    PP --> WP["WompiPasarela"]
    WP -->|"URL firmada"| NAV
    NAV -->|"redirige"| WCH["Wompi checkout alojado"]
    WCH -->|"redirect-url: /pagos/resultado?id="| VC["VistasControlador"]
    VC --> RP["RetornoPagos"]
    RP -->|"GET /v1/transactions/{id}<br/>llave privada"| WAPI["API Wompi sandbox"]
    WCH -.->|"POST /api/pagos/webhook"| PC
    RP --> CP["ConfirmacionPagos"]
    PC --> CP
    CP -->|"activa"| SS["ServicioSuscripciones"]
```

| Pieza | Archivo | Responsabilidad |
|---|---|---|
| `PasarelaPago` | `src/main/java/co/tizaia/pagos/PasarelaPago.java` | Interfaz: construir URL de checkout, consultar una transacción, verificar un evento |
| `WompiPasarela` | `src/main/java/co/tizaia/pagos/WompiPasarela.java` | Implementación Wompi; solo sandbox; `HttpClient` del JDK |
| `ServicioPagos` | `.../pagos/ServicioPagos.java` | Valida plan, fija monto y referencia en el servidor, guarda el pago pendiente |
| `RetornoPagos` | `.../pagos/RetornoPagos.java` | Retorno del usuario: consulta a Wompi y delega la confirmación |
| `ConfirmacionPagos` | `.../pagos/ConfirmacionPagos.java` | Único punto que cambia el estado del pago y activa la suscripción; transaccional e idempotente |

Cambiar de proveedor implica escribir otra clase que implemente `PasarelaPago`; la lógica de confirmación no cambia.

## 2. Secuencias

### Checkout

```mermaid
sequenceDiagram
    actor U as Usuario
    participant F as Front (planes.js)
    participant S as Servidor
    participant D as PostgreSQL
    participant W as Wompi checkout
    U->>F: Elige un plan
    F->>S: POST /api/pagos/checkout {plan} (sesión + CSRF)
    S->>S: Valida permiso pago.realizar, límite de checkouts y plan activo
    S->>D: INSERT pago (pendiente, referencia TZ-+128 bits, monto del servidor)
    S->>S: firma = SHA-256(referencia + monto + COP + secreto de integridad)
    S-->>F: {url} de checkout.wompi.co con llave pública, monto, referencia, firma y redirect-url
    F->>W: Redirige el navegador
    U->>W: Paga en el sitio de Wompi (la app nunca ve la tarjeta)
```

El monto sale de `plan.precio_cop * 100` en el servidor y el correo del usuario no va en la URL (`ServicioPagos.iniciarCheckout`, `WompiPasarela.urlCheckout`).

### Retorno

```mermaid
sequenceDiagram
    actor U as Usuario
    participant W as Wompi
    participant S as Servidor (/pagos/resultado)
    participant A as API Wompi
    participant D as PostgreSQL
    W-->>U: Redirige a redirect-url con el id de la transacción
    U->>S: GET /pagos/resultado?id=... (requiere sesión)
    S->>S: Valida id con ^[A-Za-z0-9-]{1,64}$
    S->>A: GET /v1/transactions/{id} con la llave privada (5 s)
    A-->>S: referencia, monto, moneda, estado
    S->>D: ConfirmacionPagos.confirmar (bloquea el pago, exige dueño, monto y COP)
    S-->>U: Página: aprobado, rechazado o pendiente (se recarga sola)
```

La URL por sí sola nunca activa nada: siempre se consulta a Wompi. Si Wompi no responde se muestra "pendiente".

### Webhook

```mermaid
sequenceDiagram
    participant W as Wompi (o scripts/enviar-evento-prueba.ps1)
    participant S as POST /api/pagos/webhook
    participant C as ConfirmacionPagos
    participant D as PostgreSQL
    W->>S: Evento JSON firmado (sin sesión ni CSRF)
    S->>S: Lee a lo sumo 64 KB
    S->>S: Verifica ambiente test y checksum SHA-256 en tiempo constante
    alt Firma inválida
        S-->>W: 401 y evento webhook.rechazado
    else Firma válida
        S->>C: confirmar(transacción, checksum)
        C->>D: Bloquea pago por referencia; INSERT checksum ON CONFLICT DO NOTHING
        C->>D: Si APPROVED: pago aprobado + suscripción (misma transacción)
        S-->>W: 200
    end
```

## 3. Firma de integridad y verificación de eventos

- **Integridad del checkout:** `SHA-256(referencia + montoEnCentavos + moneda + secretoIntegridad)` en hexadecimal, enviada como `signature:integrity` (`WompiPasarela.urlCheckout`). Impide que el usuario cambie el monto en la URL.
- **Evento del webhook:** el cuerpo trae `signature.properties` (lista de rutas dentro de `data`), `signature.checksum` y `timestamp`. Se concatenan, en el orden indicado, los valores de esas rutas, luego el `timestamp` y el secreto de eventos; se calcula SHA-256 y se compara con `MessageDigest.isEqual` (tiempo constante). El código exige:
  - `environment` igual a `test`;
  - que `properties` incluya `transaction.id`, `transaction.status` y `transaction.amount_in_cents`;
  - como mucho 20 propiedades, sin duplicados, solo rutas `[a-z_.]` y valores escalares;
  - JSON sin claves duplicadas y cuerpo de hasta 64 KB (`PagosControlador.MAX_CUERPO`).
- Los tres se prueban en `WompiPasarelaTest` y `WebhookApiTest`; el script de prueba usa el mismo algoritmo y `WompiPasarelaTest.elCuerpoQueGeneraElScriptDePruebaEsVerificable` lo comprueba.

## 4. Idempotencia, estados y transición

Reglas (`ConfirmacionPagos`, `Pago`, `db/migration/V1__esquema.sql`):

- Se bloquea la fila del pago (`PESSIMISTIC_WRITE`) por referencia: retorno, webhook y reintentos se serializan.
- Webhook: el `checksum` se inserta primero (`evento_pago.checksum` es único, `ON CONFLICT DO NOTHING`); si ya existía es un duplicado y no hace nada.
- La transacción de Wompi (`pago.transaccion`, única) solo se fija al aprobar; una misma transacción no puede aprobar dos pagos.
- Se exigen monto, moneda `COP`, ambiente `test` y, en el retorno, que el pago sea del usuario.
- El pago y la activación de la suscripción van en **una** transacción: si activar falla, todo se revierte y el reintento de Wompi sirve (`ActivacionFallidaTest`).

```mermaid
stateDiagram-v2
    [*] --> pendiente: checkout
    pendiente --> aprobado: APPROVED
    pendiente --> rechazado: DECLINED, VOIDED, ERROR
    rechazado --> aprobado: APPROVED posterior
    pendiente --> pendiente: PENDING
    rechazado --> rechazado: rechazo repetido (sin cambios)
    aprobado --> aprobado: cualquier otro evento (terminal)
```

Otra transacción aprobada sobre un pago ya aprobado se audita como `pago.inconsistente` y no activa de nuevo. **Limitación conocida:** un `VOIDED` posterior sobre un pago ya aprobado **no** revierte la suscripción (aprobado es terminal).

## 5. Amenazas, mitigación y prueba

| Amenaza | Mitigación | Prueba (`src/test/java/co/tizaia/pagos/`) |
|---|---|---|
| Evento falso o alterado | Checksum SHA-256 con secreto, tiempo constante; 401 y auditoría | `WebhookApiTest.cadaPropiedadFirmadaAlteradaDa401SinEfecto`, `...timestampChecksumYOrdenAlteradosDan401`, `...firmaConOtroSecretoDa401` |
| Evento de producción | Solo `environment = test` | `WebhookApiTest.ambienteDeProduccionDa401AunqueLaFirmaSeaValida` |
| Reenvío del mismo evento | `evento_pago.checksum` único | `WebhookApiTest.elMismoEventoDosVecesNoActivaDosVeces`, `...ochoEventosIgualesSimultaneosActivanUnaSolaVez` |
| Retorno y webhook a la vez | Bloqueo del pago y un solo mes | `ConfirmacionConcurrenciaTest.retornoYWebhookSimultaneosActivanUnSoloMes` |
| Monto o moneda distintos | Se comparan con el pago; `pago.inconsistente` | `WebhookApiTest.montoCambiadoNoActivaYSeAudita`, `...monedaDistintaNoActivaYSeAudita` |
| Monto manipulado en el checkout | Lo fija el servidor y lo firma | `CheckoutApiTest.creaElPagoPendienteYDevuelveLaUrlExactaSinCorreo`, `WompiPasarelaTest.firmaDeIntegridadCoincideConElVectorCalculadoAparte` |
| Retorno con id inventado o ajeno | Se consulta a Wompi; exige dueño | `RetornoPagosTest.unaReferenciaDesconocidaOUnMontoDistintoNoActivan`, `...elRetornoDeOtroUsuarioSeTrataComoInexistente` |
| Id malicioso hacia la red (SSRF) | Patrón estricto antes de armar la URL; sin redirecciones | `RetornoPagosTest.idsMaliciososSeTratanComoNoEncontradosSinTocarLaRed`, `WompiPasarelaTest.idsMaliciososNoLlegannuncaALaRed` |
| Referencia alterada en evento auténtico ya procesado | Checksum y transacción únicos, monto (riesgo residual: sección 10) | `WebhookApiTest.elMismoEventoConOtraReferenciaSeNeutralizaPorChecksumDuplicado`, `...laMismaTransaccionNoPuedeAprobarDosPagos` |
| Cuerpo enorme | Lectura acotada a 64 KB; 413 | `WebhookHttpRealTest.chunkedMayorDe64KbDa413` |
| Respuesta lenta o enorme de Wompi | 5 s totales, 64 KB, sin redirecciones; se muestra pendiente | `WompiPasarelaTest.respuestaLentaSuperaElPlazoTotal`, `...respuestaMayorDe64KbEsNoDisponible` |
| Inundación de checkouts | 10 por usuario cada 15 minutos | `CheckoutApiTest.elUndecimoCheckoutEnQuinceMinutosDa429YLaVentanaSeRenueva` |
| Inundación de la auditoría | Un evento de rechazo por IP por minuto | `WebhookApiTest.laAuditoriaDeRechazosEsUnoPorIpPorMinuto` |
| Llaves de producción por error | La pasarela queda sin configurar | `WompiPasarelaTest.llavesQueNoSonDePruebaDejanTodoSinConfigurar` |
| Fuga de secretos | No aparecen en logs, errores ni `toString` | `SecretosAusentesTest`, `WompiPasarelaTest.laClaveSecretaNoApareceEnToStringDeLasPropiedades` |
| Falla al activar tras pagar | Una sola transacción; el reintento completa | `ActivacionFallidaTest` |

## 6. PCI (RNF-03)

El servidor **no recibe, procesa ni almacena** números de tarjeta ni datos bancarios: el usuario los escribe en el checkout alojado de Wompi. `pago` guarda solo referencia, id de transacción, monto y estado. Con un checkout alojado, la referencia habitual es el cuestionario **SAQ A** de PCI DSS; esto es una orientación general y **debe confirmarse con el adquirente/proveedor** antes de operar comercialmente. Esta entrega es solo sandbox, sin datos reales.

## 7. Comparación cualitativa

Sin tarifas ni cifras: consultar la página oficial de cada proveedor y su contrato.

| Aspecto | Wompi | Stripe | PSE directo |
|---|---|---|---|
| Enfoque | Pasarela colombiana con tarjetas, PSE y otros medios locales | Pasarela global con documentación y SDK muy completos | Botón de pagos bancarios colombianos (débito desde cuenta) |
| Disponibilidad en Colombia | Orientada a comercios colombianos | **Debe confirmarse en la lista oficial de países de Stripe** para comercios en Colombia | Requiere convenio; en la práctica suele consumirse a través de un agregador o pasarela |
| Sandbox | Sí (el de este proyecto) | Sí | Depende del convenio |
| Checkout alojado | Sí | Sí | Lo da el integrador |
| Webhooks firmados | Sí (checksum con secreto de eventos) | Sí | Depende del integrador |
| Recurrencia | Posible con fuentes de pago del proveedor (a verificar en su documentación) | Soportada de forma nativa (a verificar para Colombia) | No es un medio recurrente por sí mismo |
| Elegido aquí | Sí: sandbox accesible y medios locales | No | No |

## 8. Cobro recurrente: PROPUESTA, no implementada

Hoy cada pago compra **un mes** y renovar es pagar de nuevo (`ServicioSuscripciones.activarPagado`: mismo plan vigente suma un mes). Para cobrar automáticamente haría falta:

1. **Tokenización / fuente de pago** del proveedor: guardar solo el token que devuelve Wompi (o el proveedor elegido), nunca la tarjeta.
2. **Consentimiento explícito** del usuario para el débito automático, con constancia (fecha, plan, monto) y opción visible de cancelar.
3. Una tarea programada que, antes de `vence_en`, cree un cobro con el token; el resultado entra por el mismo webhook y `ConfirmacionPagos`.
4. **Reintentos** acotados (por ejemplo, unos pocos días) con aviso al usuario; al agotarse, la suscripción vence como hoy.
5. Notificación previa al cobro y recibos (hoy no hay correo).
6. Pruebas de idempotencia para que un reintento no cobre dos veces.

## 9. Qué cambia para producción

| Tema | Hoy | Producción |
|---|---|---|
| Transporte | HTTP en `localhost` | HTTPS obligatorio; `TIZA_COOKIE_SECURE=true` |
| Llaves | Solo `pub_test_`/`prv_test_` y `environment = test`; el código **rechaza a propósito** las de producción | Habilitar llaves de producción y el ambiente de producción de forma deliberada y con pruebas nuevas |
| Dominio | `http://localhost:8080` | Dominio propio en `TIZA_BASE_URL`, URL de eventos registrada en el panel de Wompi (hoy no hay túnel) |
| Reembolsos y anulaciones | Un `VOIDED` sobre un pago aprobado **no revierte** la suscripción | Definir política y revertir o acortar la suscripción |
| Conciliación | Sin proceso | Cotejo periódico de `pago` contra los reportes de Wompi |
| Monitoreo | Tabla `evento` y panel admin | Alertas sobre `webhook.rechazado`, `pago.inconsistente`, errores 5xx y caídas de la pasarela |
| Secretos | Archivo `.env` | Gestor de secretos y rotación |
| Escala | Una instancia, límites en memoria | Sesión y límites compartidos si hay varias instancias |

## 10. Límite de la referencia no firmada

Wompi no siempre incluye la `reference` entre las propiedades firmadas del evento. Cambiar la referencia de un evento auténtico **ya procesado** no tiene efecto: el checksum no se procesa dos veces y la transacción aprobada es única por pago. Además se exigen monto y moneda, y la referencia es impredecible (`TZ-` + 128 bits).

**Riesgo residual:** quien interceptara un evento auténtico **antes** de que llegue podría reenviarlo con la referencia de otro pago pendiente del mismo monto. El tránsito por HTTPS lo hace improbable. Para producción conviene que el webhook reconsulte `GET /v1/transactions/{id}` antes de activar; hoy no lo hace para que la demostración funcione sin internet.

## 11. Qué NO está verificado

- **El sandbox real de Wompi**: no se ha ejecutado un pago de extremo a extremo con llaves reales de prueba; las pruebas usan un Wompi simulado (`FalsoWompi`).
- Que Wompi **acepte `redirect-url` hacia `localhost`** y que añada el parámetro `id` al volver. Tampoco están verificadas las tarjetas de prueba (`4242 4242 4242 4242` aprueba y `4111 1111 1111 1111` rechaza, según el plan) ni PSE con bancos de prueba.

**Plan B** si Wompi no redirige o no hay internet:

1. La página `/pagos/resultado` sin `id` muestra un formulario para escribir el **id de transacción** que muestra Wompi; la app lo consulta con la llave privada.
2. Sin internet: crear el pago desde `/planes` (queda `pendiente` aunque el sitio de Wompi no cargue), tomar la `referencia` de la URL o de `SELECT referencia, monto_centavos FROM pago ORDER BY id DESC LIMIT 1;` y enviar un evento firmado local:

```powershell
.\scripts\enviar-evento-prueba.ps1 -Referencia TZ-... -MontoCentavos 2000000
```

El script no lee `.env`: toma `WOMPI_EVENTS_SECRET` del entorno o lo pide sin eco. Solo envía a `localhost` o `127.0.0.1`. Montos: Básico 2000000, Avanzado 10000000 (centavos).
