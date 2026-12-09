# Benchmark reconocimiento facial — 2026-11-21 23:40

- CPU: AMD Ryzen 7 8845HS w/ Radeon 780M Graphics (16 procesadores lógicos), limitado a 4
- OpenCV 5.1.0, numpy 2.5.5, Python 3.12.10, hilos de OpenCV: 2, espejo: no
- Origen: cuadros sintéticos, 640x480, YuNet a 320 px de ancho
- Cuadros: 315 en 15 s (0 con cara)
- Galería sintética: 1000 socios × 10 vectores
- Servicios corriendo en esta PC: backend SUMMIT no, frontend SUMMIT no, MySQL sí, Ollama no

| Etapa | Mediana (ms) | p95 (ms) | Muestras |
|---|---:|---:|---:|
| lectura | 1.96 | 2.49 | 315 |
| deteccion | 7.55 | 8.09 | 315 |
| alineacion | - | - | 0 |
| vector | 38.21 | 40.61 | 315 |
| busqueda | 0.60 | 1.08 | 315 |

- Cuadro escaneado completo (detección + alineación + vector + búsqueda): 46.4 ms → hasta 22 cuadros por segundo de reconocimiento
- Cuadro sin nadie (solo detección): 7.5 ms
- Lectura = generar un cuadro de ruido.
- Memoria del proceso: 36 MB al arrancar, 92 MB con los modelos y la galería, 154 MB al final, pico 156 MB
