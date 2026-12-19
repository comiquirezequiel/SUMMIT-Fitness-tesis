package com.summit.backend.service;

import com.summit.backend.dto.AnalisisCertificadoDTO;
import com.summit.backend.repository.EjercicioRepository;
import com.summit.backend.service.ocr.MotorOcr;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.ObjectMapper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Verifica que cancelar una lectura en curso interrumpa de inmediato el hilo de segundo plano que espera a Ollama,
 * pida descargar el modelo de la RAM y deje sano el ejecutor para lecturas siguientes.
 */
class CancelacionLecturaIaTest {

    private static byte[] pngChico() throws IOException {
        ByteArrayOutputStream salida = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB), "png", salida);
        return salida.toByteArray();
    }

    @Test
    void cancelarLecturaInterrumpeElHiloDescargaModeloYPermiteSeguirAnalizando() throws Exception {
        OllamaClient ollama = mock(OllamaClient.class);
        MotorOcr motorOcr = mock(MotorOcr.class);
        ArchivoService archivoService = mock(ArchivoService.class);
        CertificadoMedicoService certificadoMedicoService = mock(CertificadoMedicoService.class);
        EjercicioRepository ejercicioRepository = mock(EjercicioRepository.class);

        when(ollama.isHabilitada()).thenReturn(true);
        when(ollama.getModelo()).thenReturn("qwen3-vl:2b-instruct");
        when(motorOcr.disponible()).thenReturn(false);
        when(ejercicioRepository.findAll()).thenReturn(List.of());

        CountDownLatch entroEnOllama = new CountDownLatch(1);
        CountDownLatch bloqueoInfinito = new CountDownLatch(1);
        AtomicBoolean hiloInterrumpido = new AtomicBoolean(false);
        ObjectMapper mapper = new ObjectMapper();

        when(ollama.generarJson(anyString(), anyList(), anyMap()))
                .thenAnswer(inv -> {
                    entroEnOllama.countDown();
                    try {
                        bloqueoInfinito.await(15, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        hiloInterrumpido.set(true);
                        Thread.currentThread().interrupt();
                        throw new OllamaClient.IaNoDisponibleException("Se interrumpió el pedido al asistente de IA");
                    }
                    throw new AssertionError("Debió haberse interrumpido al cancelar");
                })
                .thenAnswer(inv -> mapper.readTree("""
                        {
                          "pacienteNombre": "Santiago Aguirre",
                          "pacienteDni": "30111222",
                          "medicoNombre": "Dra. Camila Carrizo",
                          "medicoMatricula": "MP 12345",
                          "apto": true,
                          "fechaEmision": "2026-11-10",
                          "patologias": ["Asma leve"],
                          "restricciones": [],
                          "resumen": "Apto para actividad física.",
                          "senalesDeAlerta": []
                        }
                        """));

        AsistenteIaService servicio = new AsistenteIaService(
                ollama, motorOcr, archivoService, certificadoMedicoService, ejercicioRepository);
        try {
            MockMultipartFile archivo = new MockMultipartFile("archivo", "apto.png", "image/png", pngChico());
            AnalisisCertificadoDTO primera = servicio.analizarArchivo(archivo, "30111222");
            assertThat(primera.estado()).isEqualTo("LEYENDO");
            assertThat(entroEnOllama.await(5, TimeUnit.SECONDS)).isTrue();

            assertThat(servicio.cancelarLectura(primera.idLectura())).isTrue();

            // Espera breve a que el hilo capture la interrupción
            long limite = System.currentTimeMillis() + 2_000;
            while (!hiloInterrumpido.get() && System.currentTimeMillis() < limite) {
                Thread.sleep(20);
            }
            assertThat(hiloInterrumpido.get()).isTrue();
            assertThatThrownBy(() -> servicio.lectura(primera.idLectura()))
                    .isInstanceOf(NoSuchElementException.class);
            verify(ollama, timeout(2_000)).descargarModelosCargados();

            // El hilo único del ejecutor debe seguir funcionando limpio para la próxima lectura
            AnalisisCertificadoDTO segunda = servicio.analizarArchivo(archivo, "30111222");
            long finSegunda = System.currentTimeMillis() + 3_000;
            AnalisisCertificadoDTO resultado = servicio.lectura(segunda.idLectura());
            while (!"COMPLETA".equals(resultado.estado()) && System.currentTimeMillis() < finSegunda) {
                Thread.sleep(30);
                resultado = servicio.lectura(segunda.idLectura());
            }
            assertThat(resultado.estado()).isEqualTo("COMPLETA");
            assertThat(resultado.patologias()).containsExactly("Asma leve");
        } finally {
            servicio.cerrar();
        }
    }
}
