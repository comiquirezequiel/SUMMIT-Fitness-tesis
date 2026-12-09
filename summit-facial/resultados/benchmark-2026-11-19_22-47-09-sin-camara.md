# Benchmark reconocimiento facial — 2026-11-19 22:47

- CPU: AMD Ryzen 7 8845HS w/ Radeon 780M Graphics (16 procesadores lógicos)
- OpenCV 5.1.0, numpy 2.5.5, Python 3.12.10, hilos de OpenCV: 2
- Origen: cuadros sintéticos, 640x480, YuNet a 320 px de ancho
- Cuadros: 298 en 10 s (0 con cara)
- Galería sintética: 1000 socios × 10 vectores
- Servicios corriendo en esta PC: backend SUMMIT no, frontend SUMMIT no, MySQL sí, Ollama no

| Etapa | Mediana (ms) | p95 (ms) | Muestras |
|---|---:|---:|---:|
| lectura | 1.90 | 3.41 | 298 |
| deteccion | 5.91 | 7.47 | 298 |
| alineacion | - | - | 0 |
| vector | 24.00 | 29.10 | 298 |
| busqueda | 0.48 | 0.80 | 298 |

- Cuadro escaneado completo (detección + alineación + vector + búsqueda): 30.4 ms → hasta 33 cuadros por segundo de reconocimiento
- Cuadro sin nadie (solo detección): 5.9 ms
- Lectura = generar un cuadro de ruido.
- Memoria del proceso: 36 MB al arrancar, 91 MB con los modelos y la galería, 152 MB al final, pico 155 MB
