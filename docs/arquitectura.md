# Arquitectura de Tiza.ia

Documento técnico. Todo lo que afirma se puede comprobar en el código; las rutas son relativas a la raíz del proyecto. Para el contrato de endpoints, ver `docs/contrato-tecnico.md`.

## 1. Componentes

```mermaid
flowchart LR
    N["Navegador<br/>HTML Thymeleaf + JS estático"]
    subgraph APP["Aplicación Spring Boot (una instancia)"]
        SEG["Seguridad web<br/>CSRF, CSP, FiltroCuenta"]
        V["vistas"]
        U["usuarios<br/>cuentas, sesión, RBAC"]
        C["consultas"]
        S["suscripciones"]
        P["pagos"]
        A["admin"]
        AU["auditoria"]
        CR["cripto<br/>AES-GCM, PBKDF2"]
        M["MotorRespuesta<br/>MotorGemini / MotorSimulado"]
        PA["PasarelaPago<br/>WompiPasarela"]
    end
    DB[("PostgreSQL 18<br/>10 tablas, Flyway")]
    W["Wompi sandbox<br/>checkout y API"]

    N --> SEG --> V
    SEG --> U
    SEG --> C
    SEG --> P
    SEG --> A
    C --> CR
    C --> M
    U --> CR
    U --> S
    P --> PA --> W
    N -. "checkout alojado" .-> W
    W -. "webhook firmado" .-> P
    P --> S
    U --> DB
    C --> DB
    S --> DB
    P --> DB
    A --> DB
    AU --> DB
```

Capas: controlador fino, servicio transaccional, repositorio (`co.tizaia.<módulo>`). Las plantillas están en `src/main/resources/templates` y los estáticos en `src/main/resources/static`. El motor y la pasarela están detrás de interfaces (`consultas/MotorRespuesta.java`, `pagos/PasarelaPago.java`).

## 2. Modelo de datos

Migración única: `src/main/resources/db/migration/V1__esquema.sql`. Fechas `timestamptz`; ids de secuencias `seq_<tabla>`.

```mermaid
erDiagram
    usuario ||--|| llave_usuario : "tiene"
    usuario ||--o{ suscripcion : "tiene"
    usuario ||--o{ caso : "es dueño"
    usuario ||--o{ pago : "paga"
    usuario |o--o{ evento : "genera"
    plan ||--o{ suscripcion : "define"
    plan ||--o{ pago : "se paga"
    caso ||--o{ mensaje : "contiene"
    pago |o--o{ evento_pago : "confirma"

    usuario {
        bigint id PK
        varchar email UK "minúsculas"
        varchar password_hash "BCrypt"
        varchar rol "usuario o admin"
        varchar estado "activo o suspendido"
        int version_seguridad
        timestamptz email_verificado "NULL hasta confirmar"
    }
    llave_usuario {
        bigint usuario_id PK
        bytea salt_password
        int iteraciones
        bytea iv_password
        bytea dek_password "DEK envuelta"
        bytea salt_codigo "NULL junto con iv y dek"
        bytea iv_codigo
        bytea dek_codigo
        bytea iv_respaldo "NULL junto con dek_respaldo"
        bytea dek_respaldo "DEK cifrada con la llave del servidor"
    }
    token_correo {
        bigint id PK
        bigint usuario_id FK
        varchar tipo "verificar o recuperar"
        bytea hash UK "SHA-256 del token"
        varchar email "correo al que se envió"
        timestamptz vence
        timestamptz usado
    }
    rol_permiso {
        varchar rol PK
        varchar permiso PK
    }
    plan {
        varchar codigo PK
        varchar nombre
        bigint precio_cop
        boolean activo
    }
    suscripcion {
        bigint id PK
        bigint usuario_id FK
        varchar plan_codigo FK
        timestamptz vence_en
        varchar estado "ACTIVA o CANCELADA"
    }
    caso {
        bigint id PK
        bigint usuario_id FK
        bytea titulo_iv
        bytea titulo_cifrado
    }
    mensaje {
        bigint id PK
        bigint caso_id FK
        varchar autor "user o model"
        bytea iv
        bytea texto_cifrado
        smallint valoracion
    }
    pago {
        bigint id PK
        bigint usuario_id FK
        varchar plan_codigo FK
        varchar referencia UK
        varchar transaccion UK
        bigint monto_centavos
        varchar estado "pendiente, aprobado, rechazado"
    }
    evento_pago {
        bigint id PK
        bigint pago_id FK
        varchar origen "webhook o retorno"
        varchar checksum UK
    }
    evento {
        bigint id PK
        bigint usuario_id FK
        varchar tipo
        varchar detalle "nunca contenido"
    }
```

Notas verificables en el esquema: `rol_permiso` no tiene llave foránea (el rol es texto con un `CHECK`); el `CHECK` `ck_rol_permiso_admin` impide que un permiso `admin.*` pertenezca a otro rol; solo una suscripción `ACTIVA` por usuario (`ux_suscripcion_activa_usuario`); `valoracion` solo en mensajes del modelo; `evento.usuario_id` es `ON DELETE SET NULL`.

## 3. Llaves, cifrado y qué vive dónde

Código: `src/main/java/co/tizaia/cripto/`. Solo se usa `javax.crypto`.

```mermaid
flowchart TD
    PW["Contraseña"] -->|"PBKDF2-HMAC-SHA256<br/>600.000 iter. + salt propio"| KP["KEK de contraseña"]
    CO["Código de recuperación<br/>160 bits, se muestra una vez"] -->|"HMAC-SHA256(salt, etiqueta + código)"| KC["KEK de código"]
    KP -->|"AES-256-GCM, AAD dek/usuario/password"| DEK
    KC -->|"AES-256-GCM, AAD dek/usuario/codigo"| DEK
    SV["Llave del servidor<br/>TIZA_LLAVE_RESPALDO, 32 B, fuera de la BD"] -->|"AES-256-GCM, AAD dek/usuario/respaldo"| DEK
    DEK["DEK AES-256 del usuario<br/>aleatoria, una por usuario"] -->|"AES-256-GCM, IV 12 B, AAD de contenido"| T["Título y mensajes cifrados"]
```

| Dato | En disco | En memoria |
|---|---|---|
| Contraseña | Solo hash BCrypt costo 12 (`usuario.password_hash`) | Solo durante la petición; los arreglos se ponen en cero |
| Código de recuperación | Nunca; solo la DEK envuelta con él (`salt_codigo`, `iv_codigo`, `dek_codigo`) | Solo al emitirlo y mostrarlo una vez |
| Llave de respaldo del servidor | Nunca en la base: variable de entorno `TIZA_LLAVE_RESPALDO` (Railway) | Singleton `LlaveServidor`, toda la vida de la aplicación; si falta o no mide 32 bytes la app no arranca |
| DEK | Tres copias envueltas: contraseña y código (con salt e IV propios) y respaldo del servidor (`iv_respaldo`, `dek_respaldo`, sin salt: la llave ya es aleatoria) | Abierta en `LlaveAbierta`, atributo de la sesión HTTP, mientras la sesión vive |
| Título y mensajes | `bytea` cifrado + IV | Texto claro solo durante la petición con sesión abierta |

`LlaveAbierta` no es serializable, se borra al cerrar o expirar la sesión y si ya está cerrada lanza excepción en vez de operar con ceros (`cripto/LlaveAbierta.java`). Las sesiones no se persisten (`server.servlet.session.persistent: false` en `application.yml`), así que reiniciar el servidor cierra todas.

### Flujos

**Registro** (`usuarios/ServicioCuentas.java`, `registrar`): valida, calcula hash BCrypt, genera DEK y código, envuelve la DEK con ambos, guarda `usuario` y `llave_usuario` en una transacción. También guarda el respaldo de la DEK con la llave del servidor, crea el token de confirmación del correo y, tras el commit, envía el enlace. La sesión nueva recibe la DEK y la respuesta trae el código (única vez).

**Login** (`autenticar`): BCrypt contra el hash (o contra un hash señuelo si el correo no existe o está suspendido, para igualar tiempos); luego PBKDF2 abre la DEK con la contraseña; `usuarios/Autenticar.java` invalida la sesión previa, crea otra (evita fijación) y guarda la DEK. Un fallo criptográfico con contraseña correcta es un 500 genérico y no cuenta como intento.

**Cambio de contraseña** (`cambiarPassword`): verifica la actual, re-envuelve la **misma** DEK con la nueva contraseña (salt e IV nuevos), cambia el hash y sube `version_seguridad`. La sesión actual adopta la versión nueva; las otras se cierran. El código de recuperación no cambia.

**Respaldo en cuentas antiguas:** al iniciar sesión, si la cuenta aún no tiene respaldo, `ServicioCuentas.asegurarRespaldo` lo crea con la DEK recién abierta (en su propia transacción; si falla, el login sigue y solo se anota la clase de la excepción).

**Confirmación del correo** (`usuarios/ServicioCorreoCuentas.java`): el enlace `/verificar#t=<token>` lleva un token de 32 bytes aleatorios (Base64URL) en el fragmento, que no llega al servidor al abrir la página ni queda en registros ni en Referer; la base guarda solo su SHA-256 (`token_correo`). Vence en 48 h, es de un solo uso (consumo atómico con `UPDATE ... WHERE usado IS NULL`) y solo vale si el correo de la cuenta sigue siendo al que se envió. Cambiar el correo (`/api/auth/correo`, exige la contraseña actual) deja el correo sin confirmar e invalida los enlaces pendientes.

**Recuperación por correo** (`solicitarRecuperacion`, `recuperarPorCorreo`): `POST /api/auth/recuperar/solicitar` responde siempre lo mismo; solo envía el enlace (30 min, un solo uso) si la cuenta existe, está activa, tiene el correo confirmado y tiene respaldo. Con el enlace, `recuperarPorCorreo` abre la DEK con el respaldo del servidor, la re-envuelve con la contraseña nueva, sube `version_seguridad` y cierra todas las sesiones (tras el commit). El código de recuperación no cambia.

**Recuperación con código** (`recuperar`): con correo y código abre la DEK; la re-envuelve con la contraseña nueva **y** con un código nuevo, cambia el hash y cierra todas las sesiones. El historial sigue legible porque la DEK es la misma. El admin inicial no tiene código, por lo que no puede recuperar (puede emitir uno desde Configuración).

### AAD (datos autenticados adicionales)

`cripto/Aad.java` ata cada cifrado a su contexto, de modo que un texto cifrado no sirve en otro lugar:

- Envoltura: `tiza|v1|dek|usuario=<id>|<password|codigo|respaldo>`
- Contenido: `tiza|v1|usuario=<id>|caso=<id>|registro=<id>|tipo=<titulo|mensaje.user|mensaje.model>`

Si alguien intercambia filas entre casos o usuarios, o altera bits, GCM falla y la API responde 500 genérico (`ConsultasCifradoTest`). Los ids se piden a la secuencia **antes** de cifrar porque el AAD los incluye.

## 4. RBAC

Permisos del catálogo (`usuarios/Permisos.java`): `cuenta.ver`, `pago.realizar`, `historial.ver`, `consulta.crear`, `admin.resumen`, `admin.usuarios`, `admin.permisos`, `admin.planes`, `admin.eventos`. No existen permisos de RAG, documentos ni adjuntos.

Matriz inicial (semilla en `V1__esquema.sql`, editable desde el panel):

| Permiso | pendiente | basico | avanzado | admin |
|---|:-:|:-:|:-:|:-:|
| `cuenta.ver` | x | x | x | x |
| `pago.realizar` | x | x | x | x |
| `historial.ver` | x | x | x | x |
| `consulta.crear` | | x | x | x |
| `admin.*` (cinco permisos) | | | | x |

Rol efectivo, calculado en **cada petición** (`usuarios/ServicioRoles.java`, `FiltroCuenta.java`):

```mermaid
flowchart TD
    A["Petición con sesión"] --> B{"Usuario existe, activo,<br/>misma version_seguridad,<br/>sesión menor de 8 h, llave abierta?"}
    B -- No --> X["Sesión invalidada: anónimo"]
    B -- Sí --> C{"usuario.rol = admin?"}
    C -- Sí --> R1["rol admin"]
    C -- No --> D{"Suscripción ACTIVA<br/>y vence_en mayor que ahora?"}
    D -- No --> R2["rol pendiente"]
    D -- Sí --> E{"plan basico o avanzado?"}
    E -- Sí --> R3["rol = código del plan"]
    E -- No --> R2
```

Un permiso faltante responde 402 si el rol es `pendiente` y falta `consulta.crear` (el front muestra "Ver planes"), y 403 con `permisos_faltantes` y evento `acceso.denegado` en los demás casos (`usuarios/InterceptorPermisos.java`). Como el rol se recalcula, vencer una suscripción o editar la matriz surte efecto en la siguiente petición, sin reiniciar sesión. Un usuario vencido conserva `historial.ver`: puede leer, renombrar y borrar su historial, pero no crear ni responder consultas (`ConsultasApiTest.alVencerElPlanSeLeeRenombraYBorraPeroNoSeConsulta`).

## 5. Sesión opaca frente a JWT

La sesión es del servidor: cookie opaca `TIZASESION` (`HttpOnly`, `SameSite=Lax`, `Secure` configurable), 30 min de inactividad y máximo absoluto de 8 h, con CSRF en todo salvo el webhook (`config/SeguridadConfig.java`, `application.yml`).

**Por qué no JWT:** la DEK abierta tiene que existir en algún lugar mientras el usuario trabaja. Con JWT habría que ponerla dentro del token (que viaja y se almacena en el cliente) o en una caché del servidor, que equivale a una sesión. La cookie opaca mantiene la DEK solo en la memoria del servidor y permite revocar al instante (suspender, cambiar contraseña, recuperar).

**Qué nivel de RNF-02 es:** el **básico** (hash en base propia). No se implementa JWT firmado ni Auth0. RF-09 (sesión íntegra y datos entre endpoints con token de autorización) se cumple con **token de sesión opaco + token CSRF** en cada escritura. `SameSite=Lax` (no `Strict`) es necesario para no perder la sesión al volver de Wompi.

## 6. Auditoría después del commit

`auditoria/ServicioAuditoria.java` escribe la tabla `evento` en una transacción propia (`REQUIRES_NEW`) y siempre **después** de terminar la de negocio: `registrar` espera al commit; `registrarSiempre` espera a que termine (commit o rollback), para dejar rastro de los fallos.

**Por qué:** si se insertara dentro de la transacción de negocio, la llave foránea `evento.usuario_id` tomaría un bloqueo compartido sobre la fila `usuario` que la transacción de negocio ya tiene bloqueada para escribir (`PESSIMISTIC_WRITE`) desde otra conexión: la petición se bloquearía a sí misma. Lo prueba `ServicioAuditoriaTest.nuncaSeEscribeDentroDeLaTransaccionAunConLaFilaDelUsuarioBloqueada`. Un fallo de auditoría se registra en el log (solo la clase) y no rompe la petición. Nunca se guardan contraseñas, códigos, llaves ni contenido de consultas.

## 7. Modelo de amenazas y límites declarados

Protege frente a: robo de la base o de un volcado (todo texto de consultas está cifrado); un administrador de la aplicación (no puede ver consultas); un usuario que intenta leer datos ajenos (404 idéntico, filtro por dueño en cada consulta); manipulación de filas cifradas (AAD); fuerza bruta contra el login y la recuperación; falsificación de eventos de pago.

**Límites que se declaran, no se ocultan:**

1. **No es cifrado extremo a extremo.** El servidor ve el texto claro mientras la sesión está abierta (lo necesita para el motor de respuestas). El cifrado protege el almacenamiento.
2. **Existe una llave de respaldo del servidor, fuera de la base de datos** (`TIZA_LLAVE_RESPALDO`): quien tenga la base **y** esa llave puede abrir la DEK de cualquier cuenta y leer su historial. Ya no es cierto que "ni la administración puede leerlo": la separación es entre la base (que sola no sirve) y la llave (que vive en el entorno, por ejemplo en Railway). Perder la llave significa perder la recuperación por correo de las cuentas existentes (el código de recuperación y la contraseña siguen funcionando); guárdela en Railway y en un gestor de contraseñas. Perder contraseña, código **y** acceso a un correo confirmado con la llave perdida sigue siendo perder el historial.
3. **Contraseñas débiles:** quien robe la base puede probar contraseñas sin conexión contra el hash BCrypt o el sobre de la DEK. BCrypt 12 y PBKDF2 de 600.000 iteraciones lo encarecen, no lo impiden. El código de recuperación (160 bits) no es atacable así.
4. **Copias que no se pueden borrar:** la JCA no permite borrar con garantía los `String` y objetos intermedios en memoria (el texto claro, la contraseña en el JSON de entrada). Se ponen en cero los `byte[]`/`char[]` propios, pero no se promete borrado total.
5. **Límite de intentos en memoria** (`usuarios/LimiteIntentos.java`): se pierde al reiniciar y no se comparte entre instancias.
6. **Una sola instancia:** las sesiones y los contadores son locales. Escalar en horizontal exigiría sesión compartida y límites externos.
7. **El registro y el cambio de correo revelan si un correo está en uso** (409 con `campos.email`). El login y la recuperación (por código o por correo) no lo revelan: `recuperar/solicitar` responde igual exista o no la cuenta (el envío ocurre en un hilo aparte para no distinguir por el tiempo).
8. Los datos de la cuenta (nombre, correo, institución, cargo) no están cifrados; solo títulos y mensajes. La app no detecta ni anonimiza menores de edad (lo advierte `templates/legal.html`).
9. Con Gemini activo (`TIZA_GEMINI_API_KEY`), el texto de las consultas y el contexto reciente del caso **salen a Google** (API de Gemini) para generar la respuesta; el cifrado en reposo no cubre ese tránsito. En el nivel gratuito Google puede usar esos datos para mejorar sus productos. Sin llave, las respuestas son simuladas y ningún texto sale. La llave solo viaja en la cabecera `x-goog-api-key` y nunca se registra, igual que las consultas.
10. La IP de auditoría es `getRemoteAddr()`; la aplicación nunca lee `X-Forwarded-For` por sí misma. Detrás de un proxy (Railway) se activa `server.forward-headers-strategy=native` (`TIZA_FORWARD_HEADERS`): Tomcat solo acepta la cabecera si la conexión viene de una IP interna. Activarlo sin proxy de confianza permitiría falsear la IP; no activarlo con proxy haría que todos compartan una IP y los límites por IP bloqueen a todos.

## 8. Trazabilidad con CLAUDE.md

Estados: **Cumple**, **Parcial**, **Fuera de alcance**. Las pruebas están en `src/test/java/co/tizaia/`.

| Req. | Estado | Dónde está | Prueba que lo cubre |
|---|---|---|---|
| RF-01 | Cumple | `consultas/ConsultasControlador.java`, `templates/app.html` | `consultas/ConsultasApiTest` |
| RF-02 | Cumple | El contrato REST existe (`POST /api/casos/{id}/mensajes`) y responde con `MotorGemini` (API de Gemini) si hay llave, o `MotorSimulado` si no | `consultas/MotorGeminiTest`, `consultas/MotorSimuladoTest` |
| RF-03 | Cumple | `ServicioConsultas.MAX_CONTEXTO = 20`; contexto por caso | `consultas/ConsultasMemoriaTest` |
| RF-04 | Cumple | `ServicioConsultas`, `templates/historial.html` | `consultas/ConsultasApiTest` |
| RF-05 | Fuera de alcance | Sin permiso en el catálogo ni endpoint; el botón existe oculto en `app.html` | Sin prueba dedicada |
| RF-06 | Parcial | `AccesoControlador.registro` captura nombre, institución, cargo y credenciales; los datos de pago no se vinculan al registro (se pagan después, en el checkout alojado) | `usuarios/RegistroTest` |
| RF-07 | Cumple | `ServicioCuentas.autenticar` | `usuarios/LoginTest`, `usuarios/AccesoRealTest` |
| RF-08 | Cumple | `usuarios/Permisos.java`, `InterceptorPermisos`, `admin/ServicioAdminPermisos` | `usuarios/PermisosTest`, `admin/AdminPermisosTest`, `admin/AdminAccesoTest` |
| RF-09 | Cumple (sesión opaca + CSRF; no JWT) | `config/SeguridadConfig.java`, `usuarios/Autenticar.java`, `FiltroCuenta.java` | `usuarios/SesionTest`, `usuarios/SeguridadWebTest`, `usuarios/SesionesActivasTest` |
| RF-10 | Cumple (verificación visual manual) | `static/css/tiza.css`, `static/img/` | `vistas/VistasTest`, `vistas/ContratoFrontTest` |
| RF-11 | Cumple (verificación visual manual) | Plantillas con los mismos ids y clases del front de origen | `vistas/ContratoFrontTest` |
| RF-12 | Parcial | Planes de $20.000 y $100.000 en `V1__esquema.sql`; el Avanzado tiene las mismas funciones que el Básico (sin RAG) | `soporte/EsquemaTest`, `suscripciones/PlanesApiTest`, `suscripciones/ServicioSuscripcionesTest` |
| RF-13 | Parcial | Wompi sandbox: checkout, retorno y webhook (`pagos/`). No hay PSE ni Stripe; el sandbox real no está verificado | `pagos/WebhookApiTest`, `pagos/RetornoPagosTest`, `pagos/WompiPasarelaTest`, `pagos/ConfirmacionConcurrenciaTest` |
| RF-14 | Parcial | Títulos y mensajes cifrados con AES-256-GCM (`consultas/ServicioConsultas.java`). No hay documentos ni imágenes; los datos de cuenta no se cifran | `consultas/ConsultasCifradoTest`, `cripto/ServicioCriptoTest` |
| RF-15 | Cumple | Descifrado en la petición con la DEK de la sesión del dueño | `consultas/ConsultasCifradoTest`, `consultas/ConsultasApiTest` |
| RNF-01 | Cumple | BCrypt costo 12 (`config/ConfiguracionTiza.java`) | `usuarios/LoginTest`, `usuarios/ValidadorTest` |
| RNF-02 | Parcial | Nivel básico (hash propio). Sin JWT firmado ni Auth0 | `usuarios/AccesoRealTest` |
| RNF-03 | Cumple | El servidor nunca recibe datos de tarjeta; checkout alojado | `pagos/CheckoutApiTest`, `pagos/SecretosAusentesTest` |
| RNF-04 | Cumple | Dueño en cada consulta SQL; 404 idéntico; el admin no tiene endpoints de consultas | `consultas/ConsultasApiTest` (otro usuario y admin), `admin/AdminAccesoTest` |
| RNF-05 | Cumple | REST con JSON entre navegador y servidor; el motor se llama por interfaz local | `vistas/ContratoFrontTest` |
| RNF-06 | Cumple | Paquetes por módulo, capas controlador, servicio y repositorio; sin microservicios | Sin prueba dedicada |
| RNF-07 | Cumple | Spring Boot, PostgreSQL, Flyway, zonky para pruebas; Wompi sandbox gratuito | Sin prueba dedicada |
| RNF-08 | Cumple | `pom.xml`: Spring Boot 4.1.3, `java.version` 21, Maven Wrapper; se compila con el JDK 25 de IntelliJ | `mvnw verify` completo |

Qué NO se ha probado: el flujo completo contra el sandbox real de Wompi (ver `docs/propuesta-pasarela-pagos.md`, sección "Qué no está verificado"); la apariencia (RF-10, RF-11) se revisó a mano.
