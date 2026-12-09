# Benchmark reconocimiento facial — 2026-11-19 22:47

- CPU: AMD Ryzen 7 8845HS w/ Radeon 780M Graphics (16 procesadores lógicos), limitado a 4
- OpenCV 5.1.0, numpy 2.5.5, Python 3.12.10, hilos de OpenCV: 2
- Origen: cuadros sintéticos, 640x480, YuNet a 320 px de ancho
- Cuadros: 218 en 10 s (0 con cara)
- Galería sintética: 1000 socios × 10 vectores
- Servicios corriendo en esta PC: backend SUMMIT no, frontend SUMMIT no, MySQL sí, Ollama no

| Etapa | Mediana (ms) | p95 (ms) | Muestras |
|---|---:|---:|---:|
| lectura | 1.87 | 2.39 | 218 |
| deteccion | 7.05 | 7.52 | 218 |
| alineacion | - | - | 0 |
| vector | 36.07 | 39.14 | 218 |
| busqueda | 0.55 | 0.68 | 218 |

- Cuadro escaneado completo (detección + alineación + vector + búsqueda): 43.7 ms → hasta 23 cuadros por segundo de reconocimiento
- Cuadro sin nadie (solo detección): 7.0 ms
- Lectura = generar un cuadro de ruido.
- Memoria del proceso: 36 MB al arrancar, 91 MB con los modelos y la galería, 152 MB al final, pico 155 MB
