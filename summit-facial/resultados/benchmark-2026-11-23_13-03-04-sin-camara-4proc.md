# Benchmark reconocimiento facial — 2026-11-23 13:03

- CPU: AMD Ryzen 7 8845HS w/ Radeon 780M Graphics (16 procesadores lógicos), limitado a 4
- OpenCV 5.1.0, numpy 2.5.5, Python 3.12.10, hilos de OpenCV: 2, espejo: no
- Origen: cuadros sintéticos, 640x480, YuNet a 320 px de ancho
- Cuadros: 428 en 15 s (0 con cara)
- Galería sintética: 1000 socios × 10 vectores
- Servicios corriendo en esta PC: backend SUMMIT sí, frontend SUMMIT no, MySQL sí, Ollama sí

| Etapa | Mediana (ms) | p95 (ms) | Muestras |
|---|---:|---:|---:|
| lectura | 1.40 | 2.12 | 428 |
| deteccion | 5.11 | 5.79 | 428 |
| alineacion | - | - | 0 |
| vector | 27.83 | 28.89 | 428 |
| busqueda | 0.48 | 0.56 | 428 |

- Cuadro escaneado completo (detección + alineación + vector + búsqueda): 33.4 ms → hasta 30 cuadros por segundo de reconocimiento
- Cuadro sin nadie (solo detección): 5.1 ms
- Lectura = generar un cuadro de ruido.
- Memoria del proceso: 36 MB al arrancar, 91 MB con los modelos y la galería, 152 MB al final, pico 155 MB
