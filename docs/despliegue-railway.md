# Despliegue en Railway (guía paso a paso)

Esta guía publica Tiza IA en Railway con una base PostgreSQL propia. No necesita experiencia previa en servidores. La aplicación corre en **una sola réplica**: las sesiones y los límites de intentos viven en memoria.

## 0. Antes de empezar

- Pruebe todo en local: `./mvnw verify` debe pasar (las pruebas usan PostgreSQL embebido, por eso la imagen se construye con `-DskipTests`).
- Confirme que `.env` está ignorado por Git (`git status` no debe mostrarlo). Los secretos se cargan como variables en Railway, nunca en el repositorio ni en la imagen (`.dockerignore` excluye `.env`).

## 1. Subir el repositorio a GitHub (privado)

1. Cree un repositorio **privado** vacío en GitHub (sin README).
2. En la carpeta del proyecto:

```bash
git remote add origin https://github.com/<usuario>/<repositorio>.git
git push -u origin main
```

## 2. Crear el proyecto en Railway

1. En railway.com: **New Project → Deploy from GitHub repo** y elija el repositorio. Railway detecta `railway.json` y el `Dockerfile`.
2. En el mismo proyecto: **New → Database → PostgreSQL**. El servicio se llamará `Postgres` (si usa otro nombre, ajuste las referencias `${{Postgres.…}}` de la tabla).
3. El primer despliegue fallará hasta que configure las variables: es normal.

## 3. Variables del servicio de la aplicación

En el servicio de la app: **Variables**. Nunca defina `PORT` (Railway lo pone).

| Variable | Valor |
|---|---|
| `TIZA_DB_URL` | `jdbc:postgresql://${{Postgres.PGHOST}}:${{Postgres.PGPORT}}/${{Postgres.PGDATABASE}}` |
| `TIZA_DB_USER` | `${{Postgres.PGUSER}}` |
| `TIZA_DB_PASSWORD` | `${{Postgres.PGPASSWORD}}` |
| `TIZA_LLAVE_RESPALDO` | 32 bytes en Base64 (ver `.env.example`). **Obligatoria.** Use la MISMA del `.env` si migra datos; en una base nueva puede ser nueva, pero guárdela en un gestor de contraseñas: perderla inutiliza la recuperación por correo. |
| `TIZA_FORWARD_HEADERS` | `native` (ver "Proxy" abajo) |
| `TIZA_COOKIE_SECURE` | `true` |
| `TIZA_BASE_URL` | `https://<dominio>.up.railway.app` (después de generar el dominio) |
| `TIZA_ADMIN_EMAIL` / `TIZA_ADMIN_PASSWORD` | Administrador inicial (se crea solo si no hay ninguno) |
| `TIZA_MAIL_HOST`, `TIZA_MAIL_PORT`, `TIZA_MAIL_USER`, `TIZA_MAIL_PASSWORD`, `TIZA_MAIL_FROM` | SMTP (Gmail con contraseña de aplicación, o Brevo). Sin SMTP los enlaces solo salen en el log. |
| `TIZA_GEMINI_API_KEY` | Llave de Google AI Studio (ver sección 6). Sin ella las respuestas son simuladas. |
| `TIZA_GEMINI_MODELO` | Nombre del modelo; verifique el vigente en AI Studio (por defecto `gemini-4-hydrogen`). |
| `WOMPI_PUBLIC_KEY`, `WOMPI_PRIVATE_KEY`, `WOMPI_INTEGRITY_SECRET`, `WOMPI_EVENTS_SECRET` | Llaves **sandbox** de Wompi (sección 5). |
| `TIZA_CONTACTO` | Correo de contacto (opcional) |

`TIZA_SERVER_ADDRESS=0.0.0.0` ya viene fijado en el `Dockerfile`. Opcional: `TIZA_DB_POOL` (conexiones, por defecto 10; el plan gratuito de Postgres admite pocas).

## 4. Dominio público

1. En el servicio de la app: **Settings → Networking → Generate Domain**.
2. Copie la URL (`https://<dominio>.up.railway.app`) y póngala en `TIZA_BASE_URL`. Railway redespliega.

## 5. Wompi (sandbox)

1. Cree una cuenta en comercios.wompi.co y use el **modo pruebas**.
2. Copie las llaves `pub_test_…` y `prv_test_…`, el secreto de integridad y el de eventos a las variables `WOMPI_*`. El código rechaza llaves que no sean de pruebas.
3. En el panel de Wompi configure la **URL de eventos**: `https://<dominio>.up.railway.app/api/pagos/webhook`.

## 6. Gemini (IA real)

1. Entre a aistudio.google.com → **Get API key** y cree una llave. Guárdela solo en Railway (`TIZA_GEMINI_API_KEY`).
2. Verifique en AI Studio el nombre del modelo disponible y póngalo en `TIZA_GEMINI_MODELO`.
3. **Privacidad (importante):** al usar Gemini, el texto de las consultas y el contexto reciente del caso salen hacia Google. En el nivel **gratuito**, Google puede usar esos datos para mejorar sus productos y personas pueden revisarlos. Para datos reales (especialmente de menores de edad) use el **nivel de pago** con facturación activada, y recuerde a los usuarios no incluir nombres ni datos identificables de menores. La política de privacidad de la app lo advierte cuando Gemini está activo.
4. Al arrancar, el log dice `Motor de respuestas: Gemini, modelo X` (o `respuestas simuladas` si falta la llave). La llave y los textos de las consultas nunca se registran.

## 7. Proxy y direcciones IP

Railway pone un proxy delante de la aplicación. Con `TIZA_FORWARD_HEADERS=native`, Tomcat toma la IP del cliente desde `X-Forwarded-For` **solo** si la conexión llega de una IP interna/privada (el proxy). Sin esto, todos los usuarios compartirían la IP del proxy y los límites por IP (30 inicios de sesión por IP cada 15 minutos, 20 registros por IP por hora) bloquearían a todos juntos, y HSTS/cookies seguras no funcionarían. Active `native` **solo** detrás de un proxy de confianza; en local déjelo en `none`. Esta parte de Tomcat no se prueba con MockMvc: compruébela tras desplegar (la auditoría en el panel de administración debe mostrar su IP real, no una 10.x/100.x).

## 8. Verificación posterior

1. Abra `https://<dominio>.up.railway.app/login` (también es el healthcheck).
2. Regístrese y confirme el correo.
3. Inicie sesión con el administrador y revise el panel.
4. Elija un plan y pague en el sandbox de Wompi; confirme que la suscripción se activa.
5. Cree una consulta y confirme que la respuesta termina con el aviso "Respuesta generada con IA (Gemini)".

## 9. Límites conocidos

- Una sola réplica (`numReplicas: 1`): no escale horizontalmente sin sesión compartida y límites externos.
- Configure los **respaldos de la base** en Railway (Backups del servicio Postgres). Sin la `TIZA_LLAVE_RESPALDO` el respaldo de la base no sirve para recuperar cuentas por correo.
- La rotación de llaves (respaldo, Gemini) no está implementada.
- Pagos solo en sandbox; no hay cobro recurrente.
