# Contrato técnico de Tiza.ia

Complementa `plan-implementacion.md`. Si algo se contradice, gana este archivo. Todo el código, los comentarios y los mensajes van en español.

## 1. Reglas comunes

- Spring Boot 4.1.3 (Jackson 3, paquete `tools.jackson`), `java.version` 21, paquete `co.tizaia`. Sin Lombok. Inyección por constructor. DTO como `record`.
- `spring.jackson.property-naming-strategy=SNAKE_CASE`; fechas como ISO-8601 UTC (`Instant`). `spring.jpa.open-in-view=false`, `ddl-auto=validate`.
- `Clock` inyectable (bean `Clock.systemUTC()`); nada llama `Instant.now()` sin reloj.
- Controladores REST finos → servicio transaccional → repositorio. Las vistas Thymeleaf viven en `vistas`.
- Errores: `ErrorNegocio(HttpStatus, mensaje, campos, permisosFaltantes)` y un `@RestControllerAdvice`. Cuerpo: `{"error": "...", "campos": {...}?, "permisos_faltantes": [...]?}` (sin claves nulas). Un 500 nunca expone detalles. JSON mal formado es 400.
- Nunca se registra en log ni en `evento`: contraseñas, códigos, llaves, títulos ni mensajes. Las clases con secretos no los exponen en `toString`.
- Configuración `tiza.*` con `@ConfigurationProperties`; `spring.config.import=optional:file:.env[.properties]`. Secretos sin valor por defecto real.
- Nadie lee `.env`, `master.key` ni `tiza.db`, ni modifica `C:\Users\Usuario\Downloads\tiza-ia`.
- Pruebas: base `PruebaIntegracion` con PostgreSQL embebido (zonky) compartido, y reloj modificable `RelojPrueba`.
- JDK para compilar: `C:\Program Files\JetBrains\IntelliJ IDEA 2026.2.4\jbr`.

## 2. Esquema (`V1__esquema.sql`)

Todas las fechas `timestamptz`, ids `bigint` de secuencias `seq_<tabla>` (incremento 1).

| Tabla | Columnas |
|---|---|
| `usuario` | `id`, `email` (único, en minúsculas), `nombre` 120, `institucion` 160, `cargo` 80, `password_hash`, `rol` (`usuario`/`admin`), `estado` (`activo`/`suspendido`), `version_seguridad` int, `creado` |
| `llave_usuario` | `usuario_id` PK/FK, `salt_password`, `iteraciones`, `iv_password`, `dek_password`, `salt_codigo`, `iv_codigo`, `dek_codigo` (los tres de código admiten NULL juntos), `actualizado` |
| `rol_permiso` | PK (`rol`, `permiso`) |
| `plan` | `codigo` PK, `nombre`, `descripcion`, `precio_cop` (>=0), `activo` |
| `suscripcion` | `id`, `usuario_id`, `plan_codigo`, `inicio`, `vence_en`, `estado` (`ACTIVA`/`CANCELADA`), `cancelada_en`; índice único parcial: una `ACTIVA` por usuario |
| `caso` | `id`, `usuario_id` NOT NULL, `titulo_iv`, `titulo_cifrado`, `creado`, `actualizado` |
| `mensaje` | `id`, `caso_id` (ON DELETE CASCADE), `autor` (`user`/`model`), `iv`, `texto_cifrado`, `valoracion` smallint NULL (-1/1), `creado` |
| `pago` | `id`, `usuario_id`, `plan_codigo`, `referencia` única, `transaccion` única NULL, `monto_centavos`, `moneda`, `estado` (`pendiente`/`aprobado`/`rechazado`), `creado`, `actualizado` |
| `evento_pago` | `id`, `pago_id` NULL, `origen` (`webhook`/`retorno`), `checksum` único NULL, `transaccion`, `estado_pasarela`, `creado` |
| `token_correo` | `id`, `usuario_id` (ON DELETE CASCADE), `tipo` (`verificar`/`recuperar`), `hash` SHA-256 único, `email`, `creado`, `vence`, `usado` NULL |
| `evento` | `id`, `usuario_id` NULL (ON DELETE SET NULL), `tipo`, `email`, `ip`, `detalle` NOT NULL, `creado` |

Semillas: planes `basico` ("Plan Básico", 20000) y `avanzado` ("Plan Avanzado", 100000); matriz de permisos.

## 3. Roles y permisos

Rol efectivo, calculado en cada petición: `admin` si `usuario.rol='admin'`; si no, el código del plan de la suscripción vigente (`estado='ACTIVA'` y `vence_en > ahora`); si no, `pendiente`.

| Permiso | pendiente | basico | avanzado | admin |
|---|---|---|---|---|
| `cuenta.ver` Ver y editar la cuenta propia | x | x | x | x |
| `pago.realizar` Pagar o renovar un plan | x | x | x | x |
| `historial.ver` Ver el historial propio | x | x | x | x |
| `consulta.crear` Crear consultas | | x | x | x |
| `admin.resumen`, `admin.usuarios`, `admin.permisos`, `admin.planes`, `admin.eventos` | | | | x |

- Falta de permiso en API: 402 si el rol efectivo es `pendiente` y el permiso es `consulta.crear`; en otro caso 403 con `permisos_faltantes` y evento `acceso.denegado`. Sin sesión: 401 en `/api/**`, redirección a `/login?siguiente=` en vistas.
- Vistas: `/app` y `/historial` exigen `historial.ver`; `/configuracion`, `cuenta.ver`; `/admin`, `admin.resumen`. Sin permiso → plantilla `error` 403.
- PUT de matriz: solo roles y permisos del catálogo; `admin.*` solo puede estar en `admin` (400 si se intenta en otro) y `admin` lo conserva siempre.

## 4. Cifrado (`cripto`, solo `javax.crypto` y `java.security`)

- `ServicioCripto.nuevaDek()`, `cifrar(LlaveAbierta, byte[] texto, byte[] aad) → Cifrado(iv, datos)`, `descifrar(...)`. AES-256-GCM, IV 12 bytes de `SecureRandom`, tag 128.
- KEK de contraseña: PBKDF2WithHmacSHA256, 600.000 iteraciones (guardadas por fila), salt 16 bytes, 256 bits.
- KEK de código: HMAC-SHA256(salt 16 bytes, "tiza:kek-codigo:v1" || código normalizado). El código tiene 160 bits aleatorios; basta una derivación rápida. Formato Base32 Crockford, 32 caracteres en grupos de 4 con guion; al leer se ignoran espacios y guiones, mayúsculas/minúsculas, O→0 e I/L→1.
- Respaldo del servidor: la DEK también se guarda cifrada con AES-256-GCM usando directamente `TIZA_LLAVE_RESPALDO` (32 bytes en Base64, obligatoria) como KEK, sin salt, con AAD `tiza|v1|dek|usuario=<id>|respaldo`. Columnas `iv_respaldo`, `dek_respaldo` (ambas NULL o ambas presentes).
- AAD de envoltura: `tiza|v1|dek|usuario=<id>|<password|codigo>`. AAD de contenido: `tiza|v1|usuario=<id>|caso=<id>|registro=<id>|tipo=<titulo|mensaje.user|mensaje.model>`.
- `LlaveAbierta`: no `Serializable`, implementa `HttpSessionBindingListener` (borra en `valueUnbound`), `AutoCloseable`; acceso sincronizado con `usar(Function<byte[],T>)`; si ya está cerrada **lanza**, jamás opera con bytes en cero. Los arreglos temporales se ponen en cero.
- Fallo de autenticación GCM → `ErrorCripto` sin detalles.

## 5. Cuentas y sesión (`usuarios`)

- Spring Security, sesión en servidor. Principal `UsuarioSesion(id, versionSeguridad)`. La DEK va en el atributo de sesión `LlaveAbierta`. `server.servlet.session.persistent=false`, cookie `TIZASESION` HttpOnly, SameSite=Lax, `Secure` configurable, expira a los 30 min de inactividad; además máximo absoluto de 8 h.
- Filtro por petición: recarga el usuario; si está suspendido, cambió `version_seguridad`, pasaron 8 h o falta la llave, invalida la sesión y trata la petición como anónima. Calcula rol efectivo y permisos (las autoridades son los permisos).
- `SesionesActivas`: registra los `HttpSession` por usuario para invalidarlos de verdad (borra la llave al instante) al suspender, cambiar contraseña (menos la actual) y recuperar.
- CSRF activo en todo salvo `POST /api/pagos/webhook`. El token sale en `<meta name="csrf-token">` y `<meta name="csrf-header">`; `comun.js` lo envía en métodos distintos de GET. Se rota al autenticar. Un fallo CSRF responde 403 JSON.
- Cabeceras: CSP (`default-src 'self'`; estilos `'self' 'unsafe-inline' fonts.googleapis.com`; fuentes `fonts.gstatic.com`; `frame-ancestors 'none'`; `form-action 'self'`), `Referrer-Policy: strict-origin-when-cross-origin`, `nosniff`. `Cache-Control: no-store` en API y vistas privadas.
- Contraseña: 10+ caracteres, letras `[A-Za-z]` y dígitos, máximo 72 bytes UTF-8; BCrypt 12.
- `LimiteIntentos` en memoria, acotado, con `Clock`: 5 fallos por correo normalizado (exista o no) y 30 por IP en 15 min → 429. Contadores separados para login y recuperación; registro, 20 por IP por hora. Cambiar contraseña y emitir código con contraseña errada también cuentan. Correo inexistente o suspendido en login ejecuta un BCrypt señuelo y responde igual (401, "Correo o contraseña incorrectos.").

| Endpoint | Entrada | Salida |
|---|---|---|
| `POST /api/auth/registro` | `nombre,email,institucion,cargo,password,password_confirmacion,acepta_terminos(bool),plan,correo_confirmado(bool, opcional)` | 201 `{siguiente:"/planes", codigo_recuperacion}`; queda autenticado y recibe un correo de confirmación. Correo usado: 409 con `campos.email`. Posible error de escritura (gmial.com) sin `correo_confirmado=true`: 400 con `campos.email="¿Quisiste decir x?"` y `sugerencia` |
| `POST /api/auth/login` | `email,password` | `{siguiente}`: `/admin`, `/app` o `/planes` según rol |
| `POST /api/auth/logout` | — | `{siguiente:"/login"}` (también sin sesión) |
| `POST /api/auth/recuperar` | `email,codigo,password,password_confirmacion` | `{siguiente:"/login", codigo_recuperacion}`; fallo: 400 "El correo o el código no son válidos." |
| `POST /api/auth/recuperar/solicitar` | `email` | Público. 200 `{mensaje}` siempre igual (exista o no la cuenta, esté o no confirmada); envía el enlace `/recuperar/nueva#t=<token>` (30 min) solo a cuentas activas con correo confirmado. Límite: 3 por correo y 30 por IP cada 15 min (429) |
| `POST /api/auth/recuperar/correo` | `token,password,password_confirmacion` | Público. 200 `{siguiente:"/login"}`; conserva el historial, cierra todas las sesiones y no cambia el código. Fallo: 400 "El enlace no es válido o ya venció." Límite: 30 por IP cada 15 min |
| `POST /api/auth/verificar` | `token` | Público. 200 `{ok:true}` y marca el correo como confirmado; fallo: 400 "El enlace no es válido o ya venció." (token vencido a las 48 h, usado, de otro correo o inventado). Mismo límite por IP |
| `POST /api/auth/verificar/reenviar` | — | Con sesión (`cuenta.ver`). 200 `{ok:true}`: invalida los enlaces pendientes y envía otro; 409 si ya está confirmado. Cuenta para el límite de la cuenta |
| `POST /api/auth/correo` | `email,correo_confirmado(bool, opcional),actual` | Con sesión (`cuenta.ver`). Corrige el correo: exige la contraseña actual (400 con `campos.actual`), 409 si el correo está usado, 400 con `sugerencia` ante un posible error de escritura. Deja el correo sin confirmar, invalida enlaces pendientes y envía la confirmación al nuevo |
| `GET /api/auth/yo` | — | `{id,nombre,email,institucion,cargo,rol,permisos,suscripcion:{codigo,nombre,inicio,fin,estado}\|null,email_verificado}` (null si no está vigente) |
| `POST /api/auth/perfil` | `nombre,institucion,cargo` | `{ok:true}` |
| `POST /api/auth/password` | `actual,nueva,confirmacion` | `{ok:true}`; `actual` errada: 400 con `campos.actual` |
| `POST /api/auth/codigo` | `actual` | `{codigo_recuperacion}` |

- Las cargas de contraseña/código/estado bloquean la fila del usuario (`PESSIMISTIC_WRITE`) e incrementan `version_seguridad` donde corresponde.
- Admin inicial: `TIZA_ADMIN_EMAIL` y `TIZA_ADMIN_PASSWORD`; se crea solo si no existe ningún admin, con DEK y sin código.

## 6. Consultas (`consultas`)

| Endpoint | Permiso | Salida |
|---|---|---|
| `GET /api/casos` | historial.ver | `{casos:[{id,titulo,creado,actualizado}]}` por `actualizado` desc |
| `POST /api/casos` `{texto}` | consulta.crear | 201 `{caso_id, respuesta}` |
| `GET /api/casos/{id}` | historial.ver | `{id,titulo,creado,actualizado,mensajes,adjuntos:[],documentos:[]}` |
| `PATCH /api/casos/{id}` `{titulo}` | historial.ver | `{titulo}` |
| `DELETE /api/casos/{id}` | historial.ver | `{ok:true}` |
| `POST /api/casos/{id}/mensajes` `{texto}` | consulta.crear | `{respuesta}` |
| `POST /api/casos/{id}/regenerar` | consulta.crear | `{respuesta}` |
| `POST /api/mensajes/{id}/valoracion` `{valor: -1\|0\|1}` | historial.ver | `{valoracion}`; solo mensajes `model` |

Mensaje: `{id, autor, texto, creado, valoracion (null/1/-1), fuentes:[]}`. Se ignoran campos desconocidos (`usar_rag`). Texto 1–8000; título 1–120 (inicial: primera línea, 80). Dueño siempre en la consulta SQL; ajeno o inexistente → 404 idéntico. Se bloquea el caso al escribir. `MotorRespuesta.responder(List<Turno> contexto, String pregunta)` recibe los últimos 20 mensajes previos. Pregunta + respuesta en una transacción. Regenerar sobrescribe la última respuesta (mismo id, IV nuevo, valoración nula); si el último mensaje no es `model`, 409.

## 7. Suscripciones y pagos

- `ServicioSuscripciones.activar(usuarioId, planCodigo)`: bloquea al usuario. Vigente y mismo plan → `vence_en + 1 mes`. Vigente y otro plan → cancela la anterior y abre una de 1 mes desde ahora. Sin vigente → cancela la vencida y abre. Mes calendario en `America/Bogota`.
- `@Scheduled` cada minuto marca `CANCELADA` lo vencido y audita `suscripcion.cancelada`. El acceso nunca depende de él.
- `GET /api/planes` público `{planes:[{codigo,nombre,descripcion,precio_cop}]}` activos. La vista `/planes` pinta nombre y precio desde la base.
- `POST /api/pagos/checkout {plan}` (pago.realizar) → `{url}`. Plan inactivo/inexistente 400; sin llaves Wompi 503 con mensaje claro. Admin: 409 (no necesita plan).
- Estados Wompi: `APPROVED`→aprobado; `DECLINED|VOIDED|ERROR`→rechazado; `PENDING`→sigue. `aprobado` es terminal; un `APPROVED` posterior a un rechazo sí activa. Otra transacción aprobada sobre un pago ya aprobado se audita y no activa.
- `ConfirmacionPagos.confirmar(...)`: transaccional, `PESSIMISTIC_WRITE` sobre el pago por referencia, exige monto, moneda `COP` (y dueño en el retorno). Idempotente.
- Retorno `GET /pagos/resultado?id=`: requiere sesión; `id` con `^[A-Za-z0-9-]{1,64}$`; consulta la API con tiempos límite de 5 s. Sin `id`: formulario GET para ingresarlo. Pago de otro usuario = "no encontramos este pago". Fallo de red = pendiente.
- Webhook `POST /api/pagos/webhook`: `environment` debe ser `test`; `signature.properties` debe incluir `transaction.id`, `transaction.status` y `transaction.amount_in_cents`; checksum SHA-256 en tiempo constante; inválido → 401 y evento `webhook.rechazado`. Duplicado (`evento_pago.checksum`) → 200 sin efecto. Cuerpo máximo 64 KB. La referencia no siempre va firmada por Wompi: límite declarado, se mitiga con transacción única, monto y referencia impredecible (128 bits).
- Auditoría: `registro`, `login.ok`, `login.fallido`, `login.bloqueado`, `logout`, `acceso.denegado`, `password.cambiada`, `recuperacion.ok`, `recuperacion.fallida`, `codigo.emitido`, `usuario.estado`, `permisos.cambiados`, `plan.cambiado`, `suscripcion.activada`, `suscripcion.cancelada`, `pago.creado`, `pago.aprobado`, `pago.rechazado`, `pago.inconsistente`, `webhook.rechazado`. Se guardan en transacción propia (`REQUIRES_NEW`), siempre DESPUÉS de terminar la transacción de negocio: `registrar` solo tras commit, `registrarSiempre` tras commit o rollback (nunca dentro: el bloqueo de la fila `usuario` y la llave foránea de `evento` se autobloquearían).

## 8. Admin

`GET /resumen` `{usuarios,suscritos,ingresos_cop,consultas,alertas_24h}` · `GET /usuarios` `{usuarios:[{id,nombre,email,institucion,rol,estado,suscripcion_fin}]}` (rol efectivo) · `PATCH /usuarios/{id} {estado}` (nadie a sí mismo: 409; no se suspende a otro admin: 409) · `GET /permisos` `{roles,permisos:{codigo:descripcion},matriz}` · `PUT /permisos {matriz}` · `GET /planes` `{planes:[{codigo,nombre,descripcion,precio_cop,activo}]}` · `PATCH /planes/{codigo}` · `GET /eventos` `{eventos:[{creado,tipo,usuario_id,email,ip,detalle}]}` últimos 200. · `POST /usuarios/{id}/suscripcion {plan,meses,nota?}` (admin.usuarios) activa o extiende a mano un plan sin pasarela → `{plan,vence_en}`: `meses` entero 1..12, `nota` opcional hasta 200 caracteres sin controles, plan existente y activo (400), usuario inexistente (404), cuenta admin o suspendida (409). Reutiliza `ServicioSuscripciones` (la misma lógica del pago): mismo plan vigente se extiende desde `vence_en`; sin plan o vencido empieza ahora; otro plan vigente se cierra (`CANCELADA`) y el nuevo empieza ahora. Sin migración: `suscripcion` no referencia `pago`. Audita `suscripcion.activada` (usuario afectado) con detalle `Activación manual por admin <id>: plan X, N meses; nota=...` · `DELETE /usuarios/{id}/suscripcion` cancela la suscripción vigente (409 si no hay; 404 si no existe el usuario) y audita `suscripcion.cancelada` con `Cancelación manual por admin <id>`. Alertas = `login.fallido`, `login.bloqueado`, `acceso.denegado`, `webhook.rechazado`.
