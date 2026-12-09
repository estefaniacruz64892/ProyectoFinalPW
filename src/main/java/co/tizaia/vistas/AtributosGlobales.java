package co.tizaia.vistas;

import co.tizaia.consultas.MotorGemini;
import co.tizaia.consultas.MotorRespuesta;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/** Atributos disponibles en todas las plantillas. */
@ControllerAdvice(annotations = Controller.class)
public class AtributosGlobales {

    private final boolean iaReal;

    public AtributosGlobales(MotorRespuesta motor) {
        this.iaReal = motor instanceof MotorGemini;
    }

    /** Verdadero si las respuestas las genera un modelo real (Gemini) y no el motor simulado. */
    @ModelAttribute("iaReal")
    public boolean iaReal() {
        return iaReal;
    }
}
