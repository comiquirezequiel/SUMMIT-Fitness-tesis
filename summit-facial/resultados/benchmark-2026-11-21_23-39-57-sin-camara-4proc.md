# Benchmark reconocimiento facial — 2026-11-21 23:39

- CPU: AMD Ryzen 7 8845HS w/ Radeon 780M Graphics (16 procesadores lógicos), limitado a 4
- OpenCV 5.1.0, numpy 2.5.5, Python 3.12.10, hilos de OpenCV: 2, espejo: sí
- Origen: cuadros sintéticos, 640x480, YuNet a 320 px de ancho
- Cuadros: 174 en 15 s (0 con cara)
- Galería sintética: 1000 socios × 10 vectores
- Servicios corriendo en esta PC: backend SUMMIT no, frontend SUMMIT no, MySQL sí, Ollama no

| Etapa | Mediana (ms) | p95 (ms) | Muestras |
|---|---:|---:|---:|
| lectura | 1.92 | 2.37 | 174 |
| deteccion | 7.43 | 8.15 | 174 |
| alineacion | - | - | 0 |
| vector | 77.08 | 81.26 | 174 |
| busqueda | 0.55 | 0.64 | 174 |

- Cuadro escaneado completo (detección + alineación + vector + búsqueda): 85.1 ms → hasta 12 cuadros por segundo de reconocimiento
- Cuadro sin nadie (solo detección): 7.4 ms
- Lectura = generar un cuadro de ruido.
- Memoria del proceso: 37 MB al arrancar, 92 MB con los modelos y la galería, 154 MB al final, pico 156 MB
