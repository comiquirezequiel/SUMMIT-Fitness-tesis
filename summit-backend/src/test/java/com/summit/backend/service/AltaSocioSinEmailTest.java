package com.summit.backend.service;

import com.summit.backend.PruebaIntegracion;
import com.summit.backend.dto.ImportacionSociosDTO;
import com.summit.backend.dto.SocioRequestDTO;
import com.summit.backend.dto.SocioResponseDTO;
import com.summit.backend.dto.SocioUpdateRequestDTO;
import com.summit.backend.model.Rol;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * El alta de socios ya no pide el email (V9): un socio puede no tenerlo, varios a la vez, y si se carga tiene que ser
 * válido y no estar repetido.
 */
class AltaSocioSinEmailTest extends PruebaIntegracion {

    @Autowired SocioService socioService;
    @Autowired ImportacionSociosService importacion;

    private static SocioRequestDTO alta(String nombre, String dni, String email) {
        return new SocioRequestDTO(dni, nombre, email, null, null, null, null, null, null, null, null);
    }

    @Test
    void variosSociosSinEmail() {
        SocioResponseDTO uno = socioService.crearSocio(alta("Sin Email Uno", "72000001", null));
        SocioResponseDTO dos = socioService.crearSocio(alta("Sin Email Dos", "72000002", "   "));

        assertThat(uno.email()).isNull();
        assertThat(dos.email()).isNull();
        assertThat(usuarioRepository.findById(dos.idSocio()).orElseThrow().getEmail()).isNull();
    }

    @Test
    void conEmailTieneQueSerUnico() {
        socioService.crearSocio(alta("Con Email", "72000003", "con.email@test.summit"));

        assertThatThrownBy(() -> socioService.crearSocio(alta("Repite Email", "72000004", "con.email@test.summit")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("email");
    }

    @Test
    void editarSinEmailYDespuesCargarlo() {
        SocioResponseDTO socio = socioService.crearSocio(alta("Para Editar", "72000005", null));

        SocioResponseDTO sinEmail = socioService.actualizarSocio(socio.idSocio(), new SocioUpdateRequestDTO(
                "Para Editar", null, "3794000000", null, null, null, null, null, null, null));
        assertThat(sinEmail.email()).isNull();
        assertThat(sinEmail.telefono()).isEqualTo("3794000000");

        SocioResponseDTO conEmail = socioService.actualizarSocio(socio.idSocio(), new SocioUpdateRequestDTO(
                "Para Editar", "para.editar@test.summit", null, null, null, null, null, null, null, null));
        assertThat(conEmail.email()).isEqualTo("para.editar@test.summit");
    }

    @Test
    void recepcionDaDeAltaSinEmailPorLaApi() throws Exception {
        mvc.perform(post("/api/socios")
                        .header("Authorization", token(usuario(Rol.RECEPCION)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dni\":\"72000006\",\"nombreCompleto\":\"Alta Por Api\",\"telefono\":\"3794111111\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").doesNotExist());

        // Un email mal escrito se sigue rechazando
        mvc.perform(post("/api/socios")
                        .header("Authorization", token(usuario(Rol.RECEPCION)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dni\":\"72000007\",\"nombreCompleto\":\"Mal Mail\",\"email\":\"sin-arroba\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void laPlanillaPuedeTraerFilasSinEmail() {
        List<ImportacionSociosDTO.Resultado> resultados = importacion.importar(List.of(
                new ImportacionSociosDTO.Fila(2, "Planilla Uno", "72000008", "", null, null, null, null, null, null, null, null, null),
                new ImportacionSociosDTO.Fila(3, "Planilla Dos", "72000009", null, null, null, null, null, null, null, null, null, null)));

        assertThat(resultados).extracting(ImportacionSociosDTO.Resultado::estado).containsExactly("CREADO", "CREADO");
    }
}
