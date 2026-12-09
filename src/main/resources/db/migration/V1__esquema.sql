-- Esquema inicial de Tiza.ia (contrato tecnico, seccion 2).
-- Fechas timestamptz; ids bigint con secuencias seq_<tabla> (incremento 1).
-- Los textos de caso y mensaje se guardan cifrados (bytea); nunca en claro.

CREATE SEQUENCE seq_usuario      INCREMENT BY 1 START WITH 1;
CREATE SEQUENCE seq_suscripcion  INCREMENT BY 1 START WITH 1;
CREATE SEQUENCE seq_caso         INCREMENT BY 1 START WITH 1;
CREATE SEQUENCE seq_mensaje      INCREMENT BY 1 START WITH 1;
CREATE SEQUENCE seq_pago         INCREMENT BY 1 START WITH 1;
CREATE SEQUENCE seq_evento_pago  INCREMENT BY 1 START WITH 1;
CREATE SEQUENCE seq_evento       INCREMENT BY 1 START WITH 1;

-- ---------------------------------------------------------------- usuario
CREATE TABLE usuario (
    id                bigint       PRIMARY KEY DEFAULT nextval('seq_usuario'),
    email             varchar(254) NOT NULL,
    nombre            varchar(120) NOT NULL,
    institucion       varchar(160) NOT NULL,
    cargo             varchar(80)  NOT NULL,
    password_hash     varchar(100) NOT NULL,
    rol               varchar(16)  NOT NULL DEFAULT 'usuario',
    estado            varchar(16)  NOT NULL DEFAULT 'activo',
    version_seguridad integer      NOT NULL DEFAULT 0,
    creado            timestamptz  NOT NULL,
    CONSTRAINT uq_usuario_email UNIQUE (email),
    CONSTRAINT ck_usuario_email_minusculas CHECK (email = lower(email)),
    CONSTRAINT ck_usuario_rol CHECK (rol IN ('usuario', 'admin')),
    CONSTRAINT ck_usuario_estado CHECK (estado IN ('activo', 'suspendido'))
);

-- ---------------------------------------------------------- llave_usuario
CREATE TABLE llave_usuario (
    usuario_id    bigint      PRIMARY KEY REFERENCES usuario (id),
    salt_password bytea       NOT NULL,
    iteraciones   integer     NOT NULL,
    iv_password   bytea       NOT NULL,
    dek_password  bytea       NOT NULL,
    salt_codigo   bytea,
    iv_codigo     bytea,
    dek_codigo    bytea,
    actualizado   timestamptz NOT NULL,
    CONSTRAINT ck_llave_iteraciones CHECK (iteraciones > 0),
    -- Los tres datos del codigo de recuperacion van juntos o ninguno.
    CONSTRAINT ck_llave_codigo_completo CHECK (
        (salt_codigo IS NULL AND iv_codigo IS NULL AND dek_codigo IS NULL)
        OR (salt_codigo IS NOT NULL AND iv_codigo IS NOT NULL AND dek_codigo IS NOT NULL))
);

-- -------------------------------------------------------------- rol_permiso
CREATE TABLE rol_permiso (
    rol     varchar(16) NOT NULL,
    permiso varchar(48) NOT NULL,
    PRIMARY KEY (rol, permiso),
    CONSTRAINT ck_rol_permiso_rol CHECK (rol IN ('pendiente', 'basico', 'avanzado', 'admin')),
    -- Los permisos admin.* solo pueden pertenecer al rol admin.
    CONSTRAINT ck_rol_permiso_admin CHECK (permiso NOT LIKE 'admin.%' OR rol = 'admin')
);

-- --------------------------------------------------------------------- plan
CREATE TABLE plan (
    codigo      varchar(32)  PRIMARY KEY,
    nombre      varchar(80)  NOT NULL,
    descripcion varchar(400) NOT NULL,
    precio_cop  bigint       NOT NULL,
    activo      boolean      NOT NULL DEFAULT true,
    CONSTRAINT ck_plan_precio CHECK (precio_cop >= 0)
);

-- --------------------------------------------------------------- suscripcion
CREATE TABLE suscripcion (
    id           bigint      PRIMARY KEY DEFAULT nextval('seq_suscripcion'),
    usuario_id   bigint      NOT NULL REFERENCES usuario (id),
    plan_codigo  varchar(32) NOT NULL REFERENCES plan (codigo),
    inicio       timestamptz NOT NULL,
    vence_en     timestamptz NOT NULL,
    estado       varchar(16) NOT NULL,
    cancelada_en timestamptz,
    CONSTRAINT ck_suscripcion_estado CHECK (estado IN ('ACTIVA', 'CANCELADA')),
    CONSTRAINT ck_suscripcion_periodo CHECK (vence_en > inicio)
);
-- Una sola suscripcion ACTIVA por usuario.
CREATE UNIQUE INDEX ux_suscripcion_activa_usuario ON suscripcion (usuario_id) WHERE estado = 'ACTIVA';
CREATE INDEX ix_suscripcion_vence_en ON suscripcion (vence_en);

-- --------------------------------------------------------------------- caso
CREATE TABLE caso (
    id             bigint      PRIMARY KEY DEFAULT nextval('seq_caso'),
    usuario_id     bigint      NOT NULL REFERENCES usuario (id),
    titulo_iv      bytea       NOT NULL,
    titulo_cifrado bytea       NOT NULL,
    creado         timestamptz NOT NULL,
    actualizado    timestamptz NOT NULL
);
CREATE INDEX ix_caso_usuario_actualizado ON caso (usuario_id, actualizado DESC);

-- ------------------------------------------------------------------ mensaje
CREATE TABLE mensaje (
    id             bigint      PRIMARY KEY DEFAULT nextval('seq_mensaje'),
    caso_id        bigint      NOT NULL REFERENCES caso (id) ON DELETE CASCADE,
    autor          varchar(8)  NOT NULL,
    iv             bytea       NOT NULL,
    texto_cifrado  bytea       NOT NULL,
    valoracion     smallint,
    creado         timestamptz NOT NULL,
    CONSTRAINT ck_mensaje_autor CHECK (autor IN ('user', 'model')),
    CONSTRAINT ck_mensaje_valoracion CHECK (valoracion IS NULL OR valoracion IN (-1, 1)),
    -- Solo se valoran las respuestas del modelo.
    CONSTRAINT ck_mensaje_valoracion_autor CHECK (valoracion IS NULL OR autor = 'model')
);
CREATE INDEX ix_mensaje_caso ON mensaje (caso_id, id);

-- --------------------------------------------------------------------- pago
CREATE TABLE pago (
    id             bigint      PRIMARY KEY DEFAULT nextval('seq_pago'),
    usuario_id     bigint      NOT NULL REFERENCES usuario (id),
    plan_codigo    varchar(32) NOT NULL REFERENCES plan (codigo),
    referencia     varchar(64) NOT NULL,
    transaccion    varchar(64),
    monto_centavos bigint      NOT NULL,
    moneda         varchar(3)  NOT NULL,
    estado         varchar(16) NOT NULL,
    creado         timestamptz NOT NULL,
    actualizado    timestamptz NOT NULL,
    CONSTRAINT uq_pago_referencia UNIQUE (referencia),
    CONSTRAINT uq_pago_transaccion UNIQUE (transaccion),
    CONSTRAINT ck_pago_monto CHECK (monto_centavos > 0),
    CONSTRAINT ck_pago_estado CHECK (estado IN ('pendiente', 'aprobado', 'rechazado'))
);
CREATE INDEX ix_pago_usuario ON pago (usuario_id);

-- --------------------------------------------------------------- evento_pago
CREATE TABLE evento_pago (
    id              bigint      PRIMARY KEY DEFAULT nextval('seq_evento_pago'),
    pago_id         bigint      REFERENCES pago (id),
    origen          varchar(16) NOT NULL,
    checksum        varchar(128),
    transaccion     varchar(64) NOT NULL,
    estado_pasarela varchar(32) NOT NULL,
    creado          timestamptz NOT NULL,
    CONSTRAINT ck_evento_pago_origen CHECK (origen IN ('webhook', 'retorno')),
    -- UNIQUE admite varios NULL: solo los webhooks firmados llevan checksum.
    CONSTRAINT uq_evento_pago_checksum UNIQUE (checksum)
);
CREATE INDEX ix_evento_pago_pago ON evento_pago (pago_id);

-- ------------------------------------------------------------------- evento
-- Auditoria: nunca guarda contenido de consultas, contrasenas ni codigos.
CREATE TABLE evento (
    id         bigint       PRIMARY KEY DEFAULT nextval('seq_evento'),
    usuario_id bigint       REFERENCES usuario (id) ON DELETE SET NULL,
    tipo       varchar(48)  NOT NULL,
    email      varchar(254),
    ip         varchar(45),
    detalle    varchar(500) NOT NULL,
    creado     timestamptz  NOT NULL
);
CREATE INDEX ix_evento_creado ON evento (creado DESC);

-- ------------------------------------------------------------------ semillas
INSERT INTO plan (codigo, nombre, descripcion, precio_cop, activo) VALUES
    ('basico',   'Plan Básico',   'Consultas jurídicas con historial cifrado.', 20000, true),
    ('avanzado', 'Plan Avanzado', 'Mismas funciones del Plan Básico en esta entrega.', 100000, true);

INSERT INTO rol_permiso (rol, permiso) VALUES
    ('pendiente', 'cuenta.ver'),
    ('pendiente', 'pago.realizar'),
    ('pendiente', 'historial.ver'),
    ('basico',    'cuenta.ver'),
    ('basico',    'pago.realizar'),
    ('basico',    'historial.ver'),
    ('basico',    'consulta.crear'),
    ('avanzado',  'cuenta.ver'),
    ('avanzado',  'pago.realizar'),
    ('avanzado',  'historial.ver'),
    ('avanzado',  'consulta.crear'),
    ('admin',     'cuenta.ver'),
    ('admin',     'pago.realizar'),
    ('admin',     'historial.ver'),
    ('admin',     'consulta.crear'),
    ('admin',     'admin.resumen'),
    ('admin',     'admin.usuarios'),
    ('admin',     'admin.permisos'),
    ('admin',     'admin.planes'),
    ('admin',     'admin.eventos');
