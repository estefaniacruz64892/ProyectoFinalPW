package co.tizaia.usuarios;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpSessionEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

/** Registro de sesiones por usuario (sin Spring). */
class SesionesActivasTest {

    private SesionesActivas sesiones;

    @BeforeEach
    void preparar() {
        sesiones = new SesionesActivas();
    }

    @Test
    void invalidarTodasCierraLasSesionesDelUsuarioYNoLasDeOtros() {
        MockHttpSession a1 = new MockHttpSession();
        MockHttpSession a2 = new MockHttpSession();
        MockHttpSession b = new MockHttpSession();
        sesiones.registrar(1, a1);
        sesiones.registrar(1, a2);
        sesiones.registrar(2, b);

        sesiones.invalidarTodas(1);

        assertThat(a1.isInvalid()).isTrue();
        assertThat(a2.isInvalid()).isTrue();
        assertThat(b.isInvalid()).isFalse();
        assertThat(sesiones.cantidad(1)).isZero();
        assertThat(sesiones.cantidad(2)).isEqualTo(1);
    }

    @Test
    void invalidarOtrasConservaLaActual() {
        MockHttpSession actual = new MockHttpSession();
        MockHttpSession otra = new MockHttpSession();
        sesiones.registrar(1, actual);
        sesiones.registrar(1, otra);

        sesiones.invalidarOtras(1, actual);

        assertThat(actual.isInvalid()).isFalse();
        assertThat(otra.isInvalid()).isTrue();
        assertThat(sesiones.cantidad(1)).isEqualTo(1);
    }

    @Test
    void toleraSesionesYaInvalidadas() {
        MockHttpSession s = new MockHttpSession();
        sesiones.registrar(1, s);
        s.invalidate();
        sesiones.invalidarTodas(1); // no lanza IllegalStateException
        sesiones.invalidar(s);
        assertThat(sesiones.cantidad(1)).isZero();
    }

    @Test
    void elListenerQuitaLaSesionDestruida() {
        MockHttpSession s = new MockHttpSession();
        sesiones.registrar(7, s);
        sesiones.sessionDestroyed(new HttpSessionEvent(s));
        assertThat(sesiones.cantidad(7)).isZero();
    }

    @Test
    void registrarLaMismaSesionConOtroUsuarioLaMueve() {
        MockHttpSession s = new MockHttpSession();
        sesiones.registrar(1, s);
        sesiones.registrar(2, s);
        assertThat(sesiones.cantidad(1)).isZero();
        assertThat(sesiones.cantidad(2)).isEqualTo(1);
    }

    @Test
    void invalidarUnUsuarioSinSesionesNoHaceNada() {
        sesiones.invalidarTodas(99);
        sesiones.invalidarOtras(99, new MockHttpSession());
        assertThat(sesiones.cantidad(99)).isZero();
    }
}
