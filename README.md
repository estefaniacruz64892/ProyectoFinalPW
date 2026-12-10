# Tiza.ia

Plataforma web de consultas jurídicas con historial cifrado por usuario, roles, suscripciones y pagos de prueba. Proyecto académico.

**App en línea:** https://proyectofinalpw-production.up.railway.app

Documentación complementaria: [arquitectura](docs/arquitectura.md), [propuesta de pasarela de pagos](docs/propuesta-pasarela-pagos.md), [plan](docs/plan-implementacion.md) y [contrato técnico](docs/contrato-tecnico.md).

## Capturas de pantalla

**Página de inicio**

![Página de inicio de Tiza IA](docs/capturas/inicio.png)

**Inicio de sesión**

![Inicio de sesión](docs/capturas/login.png)

**Espacio de consultas: pizarrón del caso con la respuesta de Gemini, guardada cifrada**

![Consulta con respuesta de la IA](docs/capturas/consulta.webp)

**Panel de administración: usuarios, suspensión y activación manual de planes**

![Panel de administración](docs/capturas/admin.png)

## Ejecución paso a paso

Todos los comandos van en **PowerShell, abierto en la carpeta del proyecto**, y en **una misma ventana** (las variables `$env:` solo duran en esa ventana). El archivo `.env` ya trae valores de prueba que funcionan en este equipo; ábralo para ver la contraseña del administrador.

### Paso 1. Preparar la ventana (siempre)

```powershell
$env:JAVA_HOME = "C:\Program Files\JetBrains\IntelliJ IDEA 2026.2.4\jbr"
```
```powershell
$env:SPRING_PROFILES_ACTIVE = "demo"
```

El perfil `demo` habilita el script que vence suscripciones; sin él la app funciona igual.

### Paso 2. Arrancar (elija una opción)

**Opción A: prueba rápida, sin instalar nada.** Usa un PostgreSQL temporal dentro del proceso; los datos se borran al cerrar.

```powershell
.\mvnw.cmd spring-boot:test-run "-Dspring-boot.run.main-class=co.tizaia.TizaConPostgresEmbebido"
```

**Opción B: con el PostgreSQL del equipo** (los datos se conservan). Antes, una sola vez: cree la base como indica [Preparar la base de datos](#preparar-la-base-de-datos) y escriba su contraseña en `TIZA_DB_PASSWORD` del `.env`.

```powershell
.\mvnw.cmd spring-boot:run
```

La primera vez Maven descarga dependencias (requiere internet). Está listo cuando el log dice `Started`. Abra <http://localhost:8080> (siempre `localhost`, no `127.0.0.1`). Para detener: `Ctrl+C`.

### Paso 3. Recorrer la app

1. **Registro:** en `/registro` cree una cuenta y copie el código de recuperación que aparece una sola vez. Se envía un enlace para confirmar el correo (sin SMTP, el enlace aparece en el log del servidor).
2. **Sin plan:** en `/app` escriba una consulta: pide activar un plan (402).
3. **Pagar (simulado):** en `/planes` elija un plan. Con las llaves ficticias del `.env`, Wompi muestra un error: copie de la barra de direcciones el valor de `reference=TZ-...` y siga el [paso 4](#paso-4-scripts-en-una-segunda-ventana).
4. **Chat:** vuelva a <http://localhost:8080/app>. Pregunte dos veces en el mismo caso (la segunda respuesta usa la primera) y pruebe regenerar, valorar, renombrar y eliminar.
5. **Historial:** cierre sesión, vuelva a entrar y abra `/historial`.
6. **Impago:** vence la suscripción con el script del paso 4 y recargue `/app`: el historial se lee, pero no se puede consultar.
7. **Recuperar:** cierre sesión y en `/recuperar` pida el enlace por correo (el correo debe estar confirmado) o use el código; en ambos casos el historial sigue legible.
8. **Admin:** en una ventana privada del navegador entre con `TIZA_ADMIN_EMAIL` y `TIZA_ADMIN_PASSWORD` del `.env`. Revise usuarios, matriz de permisos y eventos; suspenda y reactive la cuenta de prueba.

### Paso 4. Scripts (en una segunda ventana)

Abra otra ventana de PowerShell en la carpeta del proyecto. Los scripts no leen `.env` por su cuenta; esta línea carga sus valores en la ventana:

```powershell
Get-Content .env | Where-Object { $_ -match '^\s*([A-Z_]+)=(.+)$' } | ForEach-Object { Set-Item "env:$($Matches[1])" $Matches[2] }
```

Si PowerShell dice que la ejecución de scripts está deshabilitada:

```powershell
Set-ExecutionPolicy -Scope Process Bypass
```

Confirmar un pago (reemplace la referencia; montos: Básico `2000000`, Avanzado `10000000`):

```powershell
.\scripts\enviar-evento-prueba.ps1 -Referencia TZ-PEGUE-AQUI -MontoCentavos 2000000
```

Vencer la suscripción de un usuario (requiere el perfil `demo` del paso 1):

```powershell
.\scripts\vencer-suscripcion.ps1 -Correo correo@del-usuario.test
```

### Con Wompi real

Reemplace en `.env` las cuatro variables `WOMPI_*` por las del panel de comercios del **sandbox** (`pub_test_...`, `prv_test_...`, secretos de integridad y de eventos) y reinicie. Entonces el pago del paso 3 se hace en el sitio de Wompi y, al volver, `/pagos/resultado` confirma solo. Si Wompi no lo devuelve a la app, abra `/pagos/resultado` y escriba el id de la transacción.

### Activar planes a mano (sin Wompi)

Para pagos por transferencia, convenios o cortesías, el administrador activa el plan desde `/admin`, pestaña **Usuarios**: botón **Activar plan** en la fila del usuario, elija plan, meses (1 a 12) y una nota opcional, y confirme. Si el usuario ya tiene ese plan vigente, se extiende desde su vencimiento; si no tiene plan o está vencido, empieza ahora; si tiene otro plan vigente, el nuevo lo reemplaza desde hoy (igual que al pagar otro plan). **Cancelar plan** cierra la suscripción vigente. No aplica a cuentas admin ni a cuentas suspendidas. Cada acción queda en la auditoría (`suscripcion.activada` / `suscripcion.cancelada`) con el id del admin. API: `POST` y `DELETE /api/admin/usuarios/{id}/suscripcion` ([contrato](docs/contrato-tecnico.md#8-admin)).

## Qué es y qué NO es

**Es:** una aplicación Spring Boot (Java, Thymeleaf, Spring Security, JPA, Flyway, PostgreSQL) con:

- registro con aviso de errores de escritura del correo y confirmación del correo por enlace, login, recuperación de contraseña por correo o con código y cambio de contraseña;
- roles `pendiente`, `basico`, `avanzado` y `admin`, con matriz de permisos editable;
- casos y mensajes cifrados con AES-256-GCM con una llave por usuario;
- planes y suscripciones con vencimiento (acceso decidido por `vence_en`);
- pago en el sandbox de Wompi (checkout alojado, retorno y webhook firmado);
- panel de administración y auditoría de eventos.

**No es** (fuera de alcance, ver `docs/plan-implementacion.md`):

- La IA real es opcional: con `TIZA_GEMINI_API_KEY` las respuestas las genera Gemini (`consultas/MotorGemini.java`); sin llave se usa `MotorSimulado` (`src/main/java/co/tizaia/consultas/MotorSimulado.java`) y las respuestas llevan un aviso de simulación.
- No hay RAG, base jurídica, generación de documentos ni adjuntos (el catálogo de permisos no los incluye: `src/main/java/co/tizaia/usuarios/Permisos.java`).
- No hay Auth0. El correo sale por SMTP (Gmail con contraseña de aplicación, Brevo, etc.); sin SMTP configurado, los enlaces se escriben en el log del servidor, solo para desarrollo local.
- No hay cobro recurrente (solo está descrito en la propuesta), ni pagos reales: el código rechaza llaves que no sean de pruebas.
- Está preparada para desplegarse en Railway (`Dockerfile`, `railway.json`, ver `docs/despliegue-railway.md`), pero siempre en una sola instancia.

## Despliegue

Guía paso a paso para Railway (GitHub, PostgreSQL, variables, dominio, Wompi sandbox y Gemini): [`docs/despliegue-railway.md`](docs/despliegue-railway.md).

## Requisitos

| Requisito | Detalle |
|---|---|
| JDK 21 o superior | `java.version` es 21 (`pom.xml`). En este equipo: el `jbr` de IntelliJ 2026.2.4 (JDK 25), `C:\Program Files\JetBrains\IntelliJ IDEA 2026.2.4\jbr`. El `java` del PATH es 8 y no sirve. |
| Maven | No hace falta instalarlo: se usa el Maven Wrapper (`mvnw.cmd`). La primera ejecución descarga dependencias (requiere internet). |
| PostgreSQL 18 | En `localhost:5432`. Binarios en `C:\Program Files\PostgreSQL\18\bin`. |
| Wompi (opcional) | Cuenta de comercio en sandbox para probar pagos. Sin llaves, la app arranca pero el checkout responde 503. |

## Preparar la base de datos

En PowerShell, con el superusuario `postgres` (pedirá su contraseña):

```powershell
& "C:\Program Files\PostgreSQL\18\bin\psql.exe" -h localhost -U postgres
```

Dentro de `psql`:

```sql
CREATE ROLE tizaia LOGIN;
\password tizaia
CREATE DATABASE tizaia OWNER tizaia ENCODING 'UTF8' TEMPLATE template0;
\q
```

`\password` pide la contraseña sin mostrarla: elija la suya y guárdela para el `.env`. Flyway crea las tablas al arrancar (`src/main/resources/db/migration/V1__esquema.sql`); el dueño de la base es `tizaia`, así que no se necesitan más permisos.

## Configurar `.env`

El proyecto ya incluye un `.env` con valores de prueba generados para este equipo (contraseña de admin y secretos aleatorios, llaves Wompi ficticias). Está en `.gitignore`: nunca lo suba. En otro equipo, cree el suyo a partir de la plantilla:

```powershell
Copy-Item .env.example .env
```

Se lee desde el directorio de trabajo (`spring.config.import: optional:file:.env[.properties]` en `src/main/resources/application.yml`), por eso hay que ejecutar desde la raíz.

| Variable | Para qué sirve |
|---|---|
| `TIZA_DB_URL` | URL JDBC. Por defecto `jdbc:postgresql://localhost:5432/tizaia`. |
| `TIZA_DB_USER` | Usuario de la base (`tizaia`). |
| `TIZA_DB_PASSWORD` | Contraseña que fijó con `\password`. |
| `TIZA_ADMIN_EMAIL`, `TIZA_ADMIN_PASSWORD` | Administrador inicial. Se crea solo si no existe ningún admin. La contraseña cumple la regla común: 10+ caracteres, con letras y números, máximo 72 bytes. |
| `WOMPI_PUBLIC_KEY` | Llave pública del sandbox (debe empezar por `pub_test_`). |
| `WOMPI_PRIVATE_KEY` | Llave privada del sandbox (`prv_test_`); se usa para consultar transacciones. |
| `WOMPI_INTEGRITY_SECRET` | Secreto con el que se firma el checkout. |
| `WOMPI_EVENTS_SECRET` | Secreto con el que se valida el webhook. |
| `TIZA_LLAVE_RESPALDO` | **Obligatoria.** 32 bytes en Base64: protege la copia de respaldo de la llave de datos de cada cuenta (recuperación por correo). Sin ella la aplicación no arranca. Genérela con `$b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)`. Guárdela en Railway y en un gestor de contraseñas: si se pierde, la recuperación por correo deja de funcionar para las cuentas existentes. |
| `TIZA_MAIL_HOST`, `TIZA_MAIL_PORT`, `TIZA_MAIL_USER`, `TIZA_MAIL_PASSWORD`, `TIZA_MAIL_FROM` | SMTP para los correos de confirmación y recuperación (ej. `smtp.gmail.com`, 587, contraseña de aplicación). Si `TIZA_MAIL_HOST` queda vacío, los enlaces se escriben en el log (modo desarrollo). |
| `TIZA_DEMO_CLAVE` | Clave del endpoint de demostración (solo con perfil `demo`); mínimo 16 caracteres. |
| `TIZA_BASE_URL` | URL pública de la app; de ella sale la `redirect-url` del checkout. Local: `http://localhost:8080`. |
| `TIZA_CONTACTO` | Correo de contacto opcional (pie y política de privacidad). |
| `TIZA_COOKIE_SECURE` | `true` solo si se sirve por HTTPS; `false` en demos locales en HTTP. |

El servidor escucha solo en `127.0.0.1:8080` (`server.address` y `server.port` en `application.yml`).

## Arrancar

### Desde PowerShell

```powershell
$env:JAVA_HOME = "C:\Program Files\JetBrains\IntelliJ IDEA 2026.2.4\jbr"
.\mvnw.cmd spring-boot:run
```

Con el perfil de demostración (activa `POST /demo/vencer-suscripcion`, ver `src/main/resources/application-demo.yml`):

```powershell
$env:JAVA_HOME = "C:\Program Files\JetBrains\IntelliJ IDEA 2026.2.4\jbr"
$env:SPRING_PROFILES_ACTIVE = "demo"
.\mvnw.cmd spring-boot:run
```

Abra <http://localhost:8080>.

### Desde IntelliJ

1. Abra la carpeta como proyecto Maven y use como SDK el `jbr` (JDK 25).
2. Ejecute `co.tizaia.TizaApplication`. Compruebe que *Working directory* sea la raíz del proyecto (para que lea `.env`).
3. Para el perfil demo, agregue la variable de entorno `SPRING_PROFILES_ACTIVE=demo` en la configuración de ejecución.

### Sin base de datos: PostgreSQL embebido

`co.tizaia.TizaConPostgresEmbebido` (`src/test/java/co/tizaia/TizaConPostgresEmbebido.java`) levanta un PostgreSQL real dentro del proceso y la app en el puerto 8080. Se ejecuta con el comando de la opción A del paso 2 o desde IntelliJ (vive en el código de pruebas). Los datos viven en un directorio temporal y **se pierden al cerrar**. Los secretos de `.env` (admin, Wompi, demo) se leen igual; las variables `TIZA_DB_*` se ignoran.

## Pruebas

```powershell
$env:JAVA_HOME = "C:\Program Files\JetBrains\IntelliJ IDEA 2026.2.4\jbr"
.\mvnw.cmd verify
```

Las pruebas usan PostgreSQL embebido (zonky), no requieren la base local ni Docker, y un reloj modificable para los vencimientos.

## Estructura

```
.
├── pom.xml, mvnw, mvnw.cmd      Maven y wrapper
├── .env.example                 Plantilla de configuración (copiar a .env)
├── docs/                        Plan, contrato, arquitectura y pasarela
├── scripts/
│   ├── enviar-evento-prueba.ps1 Envía un webhook de Wompi firmado a la app local
│   └── vencer-suscripcion.ps1   Vence una suscripción (solo perfil demo)
└── src/
    ├── main/java/co/tizaia/
    │   ├── usuarios/            Cuentas, sesión, RBAC, límite de intentos
    │   ├── cripto/              AES-GCM, PBKDF2, código de recuperación, respaldo del servidor, AAD
    │   ├── correo/              Envío de correo (SMTP o consola de desarrollo)
    │   ├── consultas/           Casos, mensajes, motores (Gemini / simulado)
    │   ├── suscripciones/       Planes, vigencia, vencimiento, endpoint demo
    │   ├── pagos/               Pasarela Wompi, checkout, retorno, webhook
    │   ├── admin/               Panel y matriz de permisos
    │   ├── auditoria/           Tabla de eventos
    │   ├── vistas/              Controlador de páginas Thymeleaf
    │   └── config/              Seguridad, propiedades, errores
    ├── main/resources/          application*.yml, migración Flyway, plantillas y estáticos
    └── test/java/co/tizaia/     Pruebas y TizaConPostgresEmbebido
```

## Problemas comunes

| Síntoma | Causa y solución |
|---|---|
| Maven falla al compilar o dice que Java no es compatible | Probablemente se está usando el JDK 8 del PATH. Defina `$env:JAVA_HOME` al `jbr` como arriba. |
| `Port 8080 was already in use` | Otro proceso (o una instancia anterior) usa el puerto. Ciérrelo; la app no cambia de puerto sola. |
| `password authentication failed for user "tizaia"` | `TIZA_DB_PASSWORD` no coincide con la fijada con `\password`. Cámbiela con `\password tizaia` desde `psql` como `postgres`. |
| No existe el administrador | En el log aparece "no cumple la regla de contraseñas" o "no es un correo válido": ajuste `TIZA_ADMIN_*`. Solo se crea si no hay ningún admin; si el correo ya es una cuenta normal, no se promueve. |
| Pagar responde 503 "Los pagos no están configurados" | Faltan llaves o no son de pruebas (`pub_test_`/`prv_test_`). El código rechaza llaves de producción a propósito. |
| Tras pagar en Wompi la app pide iniciar sesión otra vez | La cookie es de un host distinto. Use **siempre `http://localhost:8080`** (no `127.0.0.1`), y que `TIZA_BASE_URL` sea igual. |
| La sesión se pierde al iniciar sesión | `TIZA_COOKIE_SECURE=true` con HTTP. Déjelo en `false` en local. |
| PowerShell no deja ejecutar los scripts ("la ejecución de scripts está deshabilitada") | En esa ventana: `Set-ExecutionPolicy -Scope Process Bypass` (solo dura lo que dure la ventana). |
