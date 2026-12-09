# Benchmark reconocimiento facial — 2026-11-23 19:04

- CPU: AMD Ryzen 7 8845HS w/ Radeon 780M Graphics (16 procesadores lógicos), limitado a 4
- OpenCV 5.1.0, numpy 2.5.5, Python 3.12.10, OpenVINO 2026.4.1, hilos: 2, espejo: no
- Reconocimiento: SFace + Intel-0095 (vector de 384 valores)
- Origen: cuadros sintéticos, 640x480, YuNet a 320 px de ancho
- Cuadros: 272 en 15 s (0 con cara)
- Galería sintética: 1000 socios × 10 vectores
- Servicios corriendo en esta PC: backend SUMMIT sí, frontend SUMMIT no, MySQL sí, Ollama sí

| Etapa | Mediana (ms) | p95 (ms) | Muestras |
|---|---:|---:|---:|
| lectura | 1.84 | 2.49 | 272 |
| deteccion | 7.26 | 7.93 | 272 |
| alineacion | - | - | 0 |
| vector | 43.52 | 48.00 | 272 |
| busqueda | 1.91 | 3.06 | 272 |

- Cuadro escaneado completo (detección + alineación + vector + búsqueda): 52.7 ms → hasta 19 cuadros por segundo de reconocimiento
- Cuadro sin nadie (solo detección): 7.3 ms
- Lectura = generar un cuadro de ruido.
- Memoria del proceso: 36 MB al arrancar, 160 MB con los modelos y la galería, 226 MB al final, pico 226 MB
