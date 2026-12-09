# Plan: Tiza.ia (front existente + back nuevo en Spring Boot)

## Contexto

El foco es la gestión de usuarios y la relación usuario–consulta, con cifrado por usuario, control de suscripciones y una propuesta de pasarela.

El **front se toma de `C:\Users\Usuario\Downloads\tiza-ia\tiza-ia\tiza`** (`static/` y `templates/`) y el **back se escribe desde cero** para responder el contrato que ese front ya consume. Esa carpeta no se modifica. Del back Flask no se copia código; solo se leyó para conocer rutas y JSON. No se abrieron ni se copian `.env`, `master.key` ni `tiza.db`.

| Decisión | Valor |
|---|---|
| Stack | Java + Spring Boot (MVC, Thymeleaf, Security, Data JPA, Flyway) |
| Base de datos | PostgreSQL |
| Llave | AES-256 por usuario, protegida con contraseña y con código de recuperación |
| Respuestas | Motor simulado detrás de una interfaz |
| Pagos | Documento de arquitectura + sandbox Wompi |
| Impago | Cancelación inmediata, sin gracia; sin plan se lee, renombra y borra el historial, pero no se consulta |
| Adjuntos, RAG, documentos | Ocultos: el back no concede esos permisos |
| Recuperar contraseña | Correo + código + contraseña nueva en una pantalla |

**Fuera de alcance:** IA, RAG, agentes, base jurídica, documentos, adjuntos, Auth0, correo, despliegue y cobro recurrente (solo descrito).

## Entorno

- IntelliJ 2026.2.4 con JDK 25 (`jbr`, con `javac`); el `java` del PATH es 8. No hay Maven en PATH, PostgreSQL ni Docker.
- Spring Boot **4.1.3**, `java.version` 21, Maven Wrapper; starters `webmvc`, `thymeleaf`, `security`, `data-jpa`, `flyway`, `validation` y sus `-test`.
- **A cargo del equipo:** instalar PostgreSQL 18 y crear la base `tizaia`; crear la cuenta Wompi. Los secretos los escriben ustedes en `.env` (ignorado por Git); entrego `.env.example`.
- Pruebas con `io.zonky.test:embedded-postgres` (PostgreSQL real sin Docker): no hay que esperar la instalación.

## Front: qué se copia y qué se toca

- **Sin cambios** a `src/main/resources/static/`: `css/tiza.css`, imágenes, `admin.js`, `app.js`, `historial.js`, `lateral.js`, `planes.js`, `publico.js`, `resultado.js`.
- **Cambios mínimos:** `comun.js` (enviar la cabecera CSRF leída de un `meta`); `acceso.js` (mostrar el código al registrar y recuperar); `configuracion.js` (botón "Generar nuevo código").
- **Plantillas Jinja → Thymeleaf** en `templates/`, con el mismo HTML, ids y clases que usan los JS: `base`, `app_base`, `acceso_base` y macros pasan a fragmentos; más `landing`, `login`, `registro`, `recuperar`, `app`, `historial`, `configuracion`, `planes`, `admin`, `legal`, `resultado_pago`, cabecera, pie e iconos.
- **No se migran:** `perfil` y `redirigir` (Auth0), `restablecer`, `simulador_pago`, `_logo`, `_marca`, `_legal`, `app.html` conserva el modal documental solo porque `app.js` lo referencia (queda oculto).
- **Ajustes de contenido:** quitar la casilla "Recordar sesión" (dejaría la llave días en memoria), las ramas Auth0 y las promesas que no se cumplen (IA real, anonimización, fuentes, adjuntos, documentos) en landing, planes, ayuda y legal.
- Fuentes de Google: se conservan; sin internet se usan las de sistema.

## Contrato del back

JSON en `snake_case`; fechas ISO UTC; **ids numéricos** (el front usa `Number(id)`); errores `{error, campos?, permisos_faltantes?}`. Códigos: 400, 401, 402 (sin plan), 403, 404, 409, 429.

| Pantalla | Endpoints |
|---|---|
| Acceso | `POST /api/auth/registro` `login` `logout` `recuperar` |
| Cuenta | `GET /api/auth/yo`; `POST /api/auth/perfil` `password` `codigo` (nuevo) |
| Chat e historial | `GET/POST /api/casos`; `GET/PATCH/DELETE /api/casos/{id}`; `POST /api/casos/{id}/mensajes`, `/regenerar`; `POST /api/mensajes/{id}/valoracion` |
| Pagos | `GET /api/planes`; `POST /api/pagos/checkout` → `{url}`; `POST /api/pagos/webhook`; `GET /pagos/resultado` |
| Admin | `GET /api/admin/resumen` `usuarios` `permisos` `planes` `eventos`; `PATCH /usuarios/{id}` `/planes/{codigo}`; `PUT /permisos` |
| Vistas | `/`, `/login`, `/registro`, `/recuperar`, `/planes`, `/app`, `/historial`, `/configuracion`, `/terminos`, `/privacidad`, `/admin` |

`GET /api/casos/{id}` devuelve `adjuntos: []` y `documentos: []`, y cada mensaje `fuentes: []`, porque el front los recorre. Autores: `user` y `model`.

## Back (`src/main/java/co/tizaia/`)

Módulos: `usuarios`, `cripto`, `consultas`, `suscripciones`, `pagos`, `admin`, `auditoria`, `config`, `vistas`.

### Modelo (`db/migration/V1__esquema.sql`)

`usuario` (correo único, nombre, institución, cargo, hash, rol, estado), `llave_usuario` (1:1), `rol_permiso`, `plan`, `suscripcion`, `caso` (FK `usuario_id` NOT NULL, título cifrado), `mensaje` (FK a caso, IV y texto cifrado, valoración), `pago` (referencia y transacción únicas), `evento_pago` (checksum único) y `evento` (auditoría, nunca contenido). Los ids salen de secuencias para conocerlos antes de cifrar.

### Usuarios, roles y sesión

- Roles del front: `pendiente`, `basico`, `avanzado`, `admin`. `admin` es fijo; los demás se **calculan** por la suscripción vigente en cada petición.
- Permisos: `cuenta.ver`, `pago.realizar`, `historial.ver`, `consulta.crear`, `admin.*`. `pendiente` tiene `historial.ver` y no `consulta.crear`. La matriz es editable; `admin` conserva siempre `admin.*`. `rag.usar`, `documento.generar` y `adjunto.subir` no existen en el catálogo.
- `/app` exige `historial.ver` para poder abrir casos viejos; al enviar sin plan responde 402 y el front muestra "Ver planes". El enlace "Volver a mis consultas" aparece también para `pendiente`.
- Contraseña: regla del front (10+, letras y números), máximo 72 bytes, BCrypt 12. Bloqueo tras 5 fallos en login y recuperación; las respuestas no revelan si un correo existe.
- Sesión en servidor: cookie opaca `HttpOnly`, `SameSite=Lax` (`Strict` la perdería al volver de Wompi), CSRF, cambio de id al entrar y expiración. No es JWT porque la llave abierta vive en memoria del servidor: nivel básico de RNF-02, hay que saber defenderlo.
- Suspender una cuenta cierra sus sesiones. Nadie se suspende a sí mismo. El admin inicial sale de variables de entorno; genera su código desde Configuración. Ningún admin ve consultas ni restablece contraseñas.

### Cifrado (solo `javax.crypto`)

1. Registro: DEK AES-256 aleatoria. KEK = PBKDF2-HMAC-SHA256 (600.000 iteraciones, salt propio, distinto al de BCrypt). Se envuelve con AES-GCM dos veces: con la KEK y con el código (160 bits, mostrado una vez).
2. Login: abre la DEK, que queda solo en memoria (no serializable, persistencia de sesiones apagada) y se borra al salir o expirar.
3. Títulos y mensajes: AES-256-GCM, IV aleatorio de 12 bytes; AAD = usuario + caso + registro + tipo.
4. Cambiar contraseña re-envuelve la DEK y cierra las otras sesiones. Recuperar hace lo mismo y emite código nuevo.

**Límite a declarar:** protege ante robo de la base y frente al admin de la aplicación; no es extremo a extremo, pues el servidor ve el texto con la sesión abierta. Perder contraseña y código es perder el historial.

### Consultas y memoria

- Todo acceso filtra por dueño; un id ajeno responde 404.
- Cada mensaje descifra los últimos 20 del caso y llama a `MotorRespuesta.responder(contexto, pregunta)`. Al reabrir el caso continúa con su contexto.
- `MotorSimulado` usa de verdad el contexto y responde con encabezados `## Respuesta directa` y `## Recomendaciones`, que el front ya pinta; se rotula como simulado.
- Pregunta y respuesta se guardan en una sola transacción. Regenerar reemplaza solo la última respuesta.

### Suscripciones

- Básico $20.000 y Avanzado $100.000/mes: mismas funciones en esta entrega; la página lo dice sin prometer lo oculto.
- `vence_en` decide el acceso con un `Clock` inyectable; un `@Scheduled` marca `CANCELADA` y audita. Renovar antes suma un mes; cambiar de plan inicia periodo nuevo.
- Para demostrar el impago: script `scripts/vencer-suscripcion.ps1` (solo perfil `demo`), sin tocar el panel del front.

### Wompi (sandbox)

- `PasarelaPago` + `WompiPasarela`. El servidor fija monto y referencia, firma SHA-256 `referencia+monto+moneda+secreto` y devuelve la URL de `https://checkout.wompi.co/p/`, que `planes.js` ya abre. No se envía el correo en la URL.
- Dos confirmaciones sobre el mismo servicio transaccional e idempotente:
  - **Retorno** a `/pagos/resultado`: consulta `GET https://sandbox.wompi.co/v1/transactions/{id}` con la llave privada. La URL sola nunca activa nada. `resultado.js` recarga mientras está pendiente.
  - **Webhook** (sin CSRF): checksum de `signature.properties` en orden + `timestamp` + secreto, en tiempo constante; ambiente `test`.
- Se exige que coincidan referencia, dueño, monto y COP. Solo `APPROVED` activa.
- El retorno permite la demo **sin túnel**; el webhook se prueba con eventos firmados y `scripts/enviar-evento-prueba.ps1`, útil si falla internet.
- **Riesgo a probar primero:** Wompi no documenta si acepta `redirect-url` a `localhost` ni qué pide para dar llaves de prueba. Si no lo acepta, la página de resultado permite ingresar el id de transacción.

## Documentos

`docs/propuesta-pasarela-pagos.md` (arquitectura, secuencias, amenazas, PCI, Wompi/Stripe/PSE, recurrencia, producción), `docs/arquitectura.md` (ER, llaves, RBAC, trazabilidad) y `README.md`.

## Ejecución con subagentes (`CLAUDE.md` → Flujo de trabajo)

| Quién | Hace | No hace |
|---|---|---|
| Sesión principal | Planifica, define contratos, revisa cada entrega, prueba en navegador, decide ante reportes | Escribir el grueso del código |
| `explorer` (haiku, solo lectura) | Localizar código en el repo y en el front de origen | Proponer cambios |
| `implementer` (sonnet) | Escribir código, migraciones, plantillas, pruebas y docs de un lote cerrado | Cambiar alcance: si algo no cuadra, reporta |
| `runner` (haiku) | `mvnw verify`, arranque, búsquedas de texto en claro; reporta comando y resultado | Editar código |

Lotes de `implementer`, **en serie** porque comparten esquema y seguridad:

1. Esqueleto Maven, configuración, esquema Flyway.
2. Front: copia de estáticos y plantillas a Thymeleaf.
3. `cripto` y sus pruebas.
4. `usuarios`, sesión, RBAC, recuperación.
5. `consultas`, memoria, regenerar, valorar.
6. `suscripciones`.
7. `pagos` (Wompi).
8. `admin` y `auditoria`.
9. Documentación y scripts.

Ciclo por lote: encargo con archivos, contrato y criterio de terminado → `implementer` → `runner` ejecuta pruebas → reviso el código → correcciones vuelven a `implementer` → siguiente lote. Los lotes 3, 4 y 7 los leo línea por línea por ser seguridad. Un "ok" de `runner` no sustituye leer la salida de las pruebas.

Antes del lote 1 compruebo que los tres tipos estén cargados en la sesión: se crearon con ella abierta y la lista que recibí al inicio no los incluye. Si no aparecen, pido reiniciar la sesión en vez de sustituirlos por otros agentes.

Ningún encargo permite leer `.env`, `master.key` ni `tiza.db`, ni modificar la carpeta de Descargas.

## Calendario

| Fecha | Entrega |
|---|---|
| 1 dic | Esqueleto, esquema, front migrado con rutas; prueba temprana de Wompi si hay llaves |
| 2–3 dic | Usuarios, RBAC, llaves, recuperación, configuración y admin |
| 4 dic | Casos, cifrado, memoria, regenerar y valorar |
| 5 dic | Suscripciones |
| 6 dic | Wompi y documento de pagos |
| 7 dic | Pruebas, endurecimiento, documentación |
| 8 dic | Verificación final, sin cambios de código |

## Verificación

1. `mvnw verify` con JDK 25: cripto (AAD alterada, llave ajena, contraseña errada), cuentas y recuperación conservando historial, aislamiento 404/403, CSRF, RBAC, memoria por caso, límites de `vence_en` con el job apagado y pagos (firma, duplicado, retorno y webhook simultáneos, monto cambiado, rechazo).
2. Prueba de contrato: los campos JSON que lee cada JS del front y sus códigos de error.
3. Navegador, en escritorio y móvil, comparando con las plantillas originales: registro → código → pago → chat → renombrar, regenerar, valorar, eliminar → salir → entrar → historial. Sin errores de consola ni llamadas 404.
4. Adjuntar, "Base normativa" y "Generar documento" no aparecen con ningún rol, incluido admin.
5. `SELECT`, `pg_dump` y logs: la frase de prueba no aparece en claro.
6. Wompi: `4242 4242 4242 4242` aprueba, `4111 1111 1111 1111` rechaza, PSE con bancos de prueba. Sin sus llaves se reporta como no verificado.
7. Vencer la suscripción: lee el historial, no consulta, paga y vuelve a consultar.
