-- Confirmacion de correo, recuperacion por correo y respaldo de la DEK con la llave del servidor.

-- ------------------------------------------------------------------ usuario
-- Instante en que la persona confirmo su correo; NULL mientras no lo haya hecho.
ALTER TABLE usuario ADD COLUMN email_verificado timestamptz;

-- ------------------------------------------------------------------ llave_usuario
-- Tercer sobre de la DEK: cifrada con la llave del servidor (AES-256-GCM, sin salt). Opcional
-- (las cuentas anteriores lo reciben al iniciar sesion); IV y datos van juntos o ninguno.
ALTER TABLE llave_usuario
    ADD COLUMN iv_respaldo  bytea,
    ADD COLUMN dek_respaldo bytea,
    ADD CONSTRAINT ck_llave_respaldo_completo CHECK (
        (iv_respaldo IS NULL AND dek_respaldo IS NULL)
        OR (iv_respaldo IS NOT NULL AND dek_respaldo IS NOT NULL));

-- ------------------------------------------------------------------ token_correo
CREATE SEQUENCE seq_token_correo INCREMENT BY 1 START WITH 1;

-- Enlaces de un solo uso enviados por correo. Solo se guarda el SHA-256 del token.
CREATE TABLE token_correo (
    id         bigint       PRIMARY KEY DEFAULT nextval('seq_token_correo'),
    usuario_id bigint       NOT NULL REFERENCES usuario (id) ON DELETE CASCADE,
    tipo       varchar(16)  NOT NULL,
    hash       bytea        NOT NULL UNIQUE,
    -- Correo al que se envio: el token de verificacion solo vale si sigue siendo el correo de la cuenta.
    email      varchar(254) NOT NULL,
    creado     timestamptz  NOT NULL,
    vence      timestamptz  NOT NULL,
    usado      timestamptz,
    CONSTRAINT ck_token_correo_tipo CHECK (tipo IN ('verificar', 'recuperar')),
    CONSTRAINT ck_token_correo_vigencia CHECK (vence > creado)
);

CREATE INDEX ix_token_correo_usuario_tipo ON token_correo (usuario_id, tipo);
