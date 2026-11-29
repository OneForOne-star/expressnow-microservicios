package cl.duoc.expressnow.seguimiento.mensajeria;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integración: al registrar un evento de seguimiento se publica EstadoEnvioActualizado
 * (después del commit), y si la regla de negocio falla no se publica nada.
 */
@SpringBootTest
@AutoConfigureMockMvc
class PublicacionEventosTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private PublicadorEventos publicador;

    @Test
    void registrarEventoPublicaEnLaCola() throws Exception {
        String resp = mvc.perform(post("/api/v1/seguimientos").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"envioId\":501,\"codigoSeguimiento\":\"EXN-QUEU2345\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(resp.replaceAll("^\\{\"id\":(\\d+).*", "$1"));
        reset(publicador);

        mvc.perform(post("/api/v1/seguimientos/{id}/eventos", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"estado\":\"RETIRADO\",\"descripcion\":\"Retirado en origen\"}"))
                .andExpect(status().isCreated());

        verify(publicador, times(1)).publicar(argThat(e ->
                e.envioId() == 501L
                        && "RETIRADO".equals(e.estado())
                        && "EXN-QUEU2345".equals(e.codigoSeguimiento())
                        && e.eventoId() != null
                        && e.fechaEvento() != null));

        // Regla de negocio violada (REGISTRADO solo al abrir) → 409 y NO se publica
        reset(publicador);
        mvc.perform(post("/api/v1/seguimientos/{id}/eventos", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"estado\":\"REGISTRADO\",\"descripcion\":\"No permitido\"}"))
                .andExpect(status().isConflict());
        verify(publicador, never()).publicar(any());
    }
}
