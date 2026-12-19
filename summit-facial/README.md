# SUMMIT facial

Reconocimiento facial para el ingreso al gimnasio, 100 % local y en CPU. Corre en la misma PC que SUMMIT: mira la
cámara y, cuando reconoce a un **socio**, SUMMIT aplica las mismas reglas que con el DNI y muestra la ficha en *Control
de acceso*, en el tablero de recepción. Cuando reconoce a un **profesor**, marca la entrada o la salida de su turno.

- Detección: **YuNet**. Reconocimiento: **SFace + Intel-0095** juntos. Cada uno convierte la cara en un vector (128 y
  256 números) y el vector guardado los une (384 números): la similitud entre dos caras es el promedio de la de SFace
  y la de Intel. YuNet y SFace vienen de OpenCV Zoo y corren con OpenCV; face-reidentification-retail-0095 viene del
  Open Model Zoo de Intel y corre con OpenVINO. Sin PyTorch ni placa de video. Los tres son de uso comercial libre
  (MIT y Apache 2.0).
- **No se guardan imágenes:** solo los vectores, unos 1,5 KB cada uno. Por socio: 5 del alta + hasta 5 lecturas
  recientes ≈ 15 KB.
- Con SUMMIT (fase 2), los vectores están en MySQL **cifrados** (AES-256-GCM) y se borran con la baja del socio o al
  desactivar al profesor. Solo se enrola a quien firmó el consentimiento por escrito (Ley 25.326); sin él sigue con el
  DNI. Queda registrado quién hizo el alta, cuándo se retiró el consentimiento y quién lo retiró.
- El prototipo de la fase 1 (`prototipo.py`, `enrolar.py --id`) usa un JSON local **sin cifrar**, solo para pruebas
  (`datos/`, fuera de git).

## En la PC del gimnasio

Se instala con `instalacion\windows\instalar-facial.ps1` en Windows (ver *El ingreso por reconocimiento facial* en `INSTALACION.md`) o con `instalacion/linux/instalar-facial.sh` en Linux: copia
el programa a `C:\SUMMIT\facial` (o `/opt/summit/facial` en Linux), genera las claves y programa la tarea **SUMMIT - Camara** (en Windows) o el servicio `summit-camara.service` (en Linux, con `backend_camara = "auto"` y acceso al grupo `video`), que arranca
`servicio.py --registro logs\camara.log` sin ventana cuando el usuario de recepción inicia sesión. El servicio:

- **no se cierra si la cámara falla**: si no está o deja de dar imagen, reintenta cada 10 segundos y recepción ve
  "La cámara no responde" (el DNI sigue andando);
- **se apaga y se prende desde el panel** con el botón de la cámara, sin cerrarse (y si estaba cerrado, el botón lo
  abre con la tarea);
- **le presta la cámara al navegador** mientras recepción saca la foto de un socio;
- **espera al backend** si arrancó antes que SUMMIT;
- **no pierde un ingreso si SUMMIT no responde**: lo reintenta una vez por segundo durante 15 segundos
  (`reintentar_ingreso_s`), aunque la persona ya se haya ido;
- **no se cuelga por un error**: si un cuadro da error lo anota y sigue con el próximo, y que no se puedan anotar los
  puntajes (por ejemplo, el archivo abierto en Excel) no frena nada. Si el error se repite cuadro tras cuadro, el botón
  de la cámara dice "El reconocimiento falla";
- **no corre dos veces** (toma el puerto local 47811 como cerrojo);
- deja lo que pasa en `logs\camara.log`, un archivo por día (`camara.log.AAAA-MM-DD`) que se conserva 30 días. Anota
  el id del socio y no el nombre: quién es se ve en el panel. Un `camara.log.1` de versiones anteriores (con nombres)
  se puede borrar a mano.

La clave que cifra los vectores (`FACIAL_CLAVE`) va dentro de cada copia de seguridad de SUMMIT y la restauración la
repone. Las instrucciones de abajo son para desarrollo.

## Conectado a SUMMIT (fase 2)

1. **Claves del backend.** En `summit-backend/src/main/resources/application-local.properties` completá
   `FACIAL_TOKEN` y `FACIAL_CLAVE`, cada una generada con este comando (ver el `.example`):

   ```powershell
   $b = [byte[]]::new(32); [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
   ```

   Reiniciá el backend. Sin esas dos claves el ingreso facial queda apagado y SUMMIT anda igual. **Si se pierde o se
   cambia `FACIAL_CLAVE`, los vectores guardados no se pueden leer y hay que volver a enrolar a todos.**
2. **Token del servicio.** Creá `config.local.json` en esta carpeta (está fuera de git) con el mismo token:
   `{"summit_token": "<el mismo FACIAL_TOKEN>"}`.
3. **Servicio de la cámara:**

   ```powershell
   .\.venv\Scripts\python servicio.py
   ```

   Corre sin ventana (`--ventana` muestra lo que ve la cámara, para probar). En *Control de acceso* aparece el botón de
   la cámara en verde ("Cámara prendida"); cuando reconoce a un socio, su ficha aparece sola, con la marca
   "Reconocimiento facial" para que recepción compare la foto con la persona. En la actividad en vivo cada ingreso
   lleva un ícono de cómo entró: la cara (por la cámara) o la tarjetita (con el DNI). Si no reconoce a la persona no
   avisa nada: recepción le pide el DNI.

   **Botón de la cámara** (Control de acceso): verde prendida, rojo apagada y, mientras cambia, titila entre los dos.
   Apagada, el servicio suelta la cámara (el navegador u otro programa la pueden usar) y deja de reconocer, pero sigue
   corriendo; se entera en menos de un segundo (encabezado `X-Summit-Camara` de `/pedido` y `/estado`). Si se reinicia
   el backend, vuelve a quedar prendida. Y si el backend deja de responder (se cerró o se está reiniciando) durante
   `soltar_sin_summit_s` (10 segundos), el programa también suelta la webcam, porque sin backend no puede registrar a
   nadie; la vuelve a tomar sola cuando el backend responde. Cerrar el panel o el backend no cierra este programa. Si este programa no está corriendo, el botón además lo abre:
   - **En la PC del gimnasio** en Windows el backend es un servicio de Windows: corre aparte de la sesión de recepción, sin
     escritorio, y desde ahí la webcam no anda. Por eso no lo abre él mismo: le pide a Windows la tarea
     **SUMMIT - Camara** (`schtasks /Run`), que lo abre en la sesión de recepción. `instalar-facial.ps1` deja la tarea en
     `FACIAL_TAREA_SERVICIO` y le da a la cuenta del backend permiso para correr esa tarea (solo leerla y correrla). En Linux, `instalar-facial.sh` crea `summit-camara.service` y configura `FACIAL_CARPETA_SERVICIO` con permisos compartidos en el grupo `summit-facial` y `video`.
   - **En desarrollo**, con `FACIAL_CARPETA_SERVICIO` (la ruta de esta carpeta) en `application-local.properties`, el
     backend lo abre directamente: alcanza con levantar el backend y el panel.

   **Aviso de ingresos** (barra de arriba del panel, donde estaba la campanita): cada ingreso por DNI o por la cámara
   aparece un momento en verde (pudo pasar, con los días de cuota que le quedan) o en rojo (no es socio, o la falta que
   no lo deja pasar), en cualquier pantalla del panel. Tocándolo se ven los últimos de hoy.

4. **Alta de un socio, desde el panel (fase 4):** en la ficha del socio, sección *Membresía*, recuadro *Ingreso facial*:
   **Alta facial** (o **Volver a enrolar**). Recepción tilda que el socio firmó el consentimiento por escrito y, si
   quiere, que la mejor captura quede como foto del socio. El servicio toma el pedido, pausa el reconocimiento y saca
   las 5 capturas de frente solo, mientras el panel muestra qué hacer ("Acercate", "Mirá de frente", "Esa salió
   distinta: mejorá la luz") y cuántas lleva. Se puede cancelar en cualquier momento. **Con la cámara apagada** desde
   el botón también se puede: el servicio la prende solo para el alta (el botón dice "Haciendo un alta facial") y
   después la vuelve a soltar, sin reconocer a nadie. Si el programa está cerrado y el backend sabe abrirlo (la tarea
   del gimnasio o `FACIAL_CARPETA_SERVICIO`), lo abre. **Borrar datos faciales** borra
   los vectores y deja el consentimiento como retirado (también pasa solo con la baja del socio). Si la cara se parece a
   la de otra persona ya enrolada (`umbral_parecido_alta`), el alta se hace igual y el panel lo avisa: puede ser la misma
   persona con dos cuentas, y entonces la cámara no reconocería a ninguna de las dos.

   **El alta de un profesor** es igual, pero la hace el **administrador**, en *Gestión de personal > Equipo* (el botón
   de la cara): con ella el profesor marca sus horas de trabajo. Recepción no la puede hacer, ni desde el panel ni con
   `enrolar.py`.

   Sin el panel, el alta de un socio también se puede hacer desde acá con el socio frente a la cámara (y el servicio
   cerrado):

   ```powershell
   .\.venv\Scripts\python enrolar.py --dni 30123456 --consentimiento
   ```

La cámara la usa un solo programa a la vez. Por eso, cuando se abre la ventana **Foto del socio** del panel (en
recepción, en la ficha y en el alta de un socio nuevo), el servicio **le presta la cámara al navegador**: la suelta
(`POST /api/facial/camara/prestamo`, encabezado `X-Summit-Camara: PRESTADA`), el navegador la abre y recepción ve la
cámara en vivo y saca la foto cuando la cara se ve bien. Mientras tanto no reconoce a nadie (el botón de la cámara dice
"Cámara en uso para una foto"). Al cerrar la ventana la vuelve a tomar sola; si el navegador se cierra sin avisar, el
préstamo vence al minuto. No se presta en medio de un alta facial. Esa foto no es un dato biométrico: no se calcula
ningún vector.

## Los profesores

Para SUMMIT, que la cámara reconozca a un profesor es lo mismo que si marcara con el DNI: si no tiene un turno en curso es
su **entrada**; si lo tiene, su **salida**. Recepción ve la ficha de siempre (con "Reconocimiento facial") y el aviso en la
barra. El DNI y la cara se pueden mezclar: es el mismo turno.

- Si la cámara lo vuelve a ver dentro de los 2 minutos no se registra nada ni se avisa. Pasado ese tiempo, otro paso por
  delante de la cámara cuenta: recepción lo corrige con "Es una entrada" / "Es una salida" (15 minutos) y el administrador,
  después, en *Asistencia del personal*.
- Si lo confundió con otra persona, **"No es esta persona: anular"** (en la ficha, o ↶ en la actividad si fue una entrada)
  deshace ese paso durante 15 minutos: la entrada no cuenta, o el turno que se había cerrado sigue en curso. Queda como
  corrección de quien lo hizo y se borra la lectura, para que la cámara no aprenda del error.
- Recepción y los administradores no entran por la cara: están siempre delante de la cámara y marcan con el DNI.

## Si la cámara se equivoca: anular el ingreso (fase 3)

En la ficha que aparece sola, el botón **"No es esta persona: anular"** (en un ingreso por DNI dice "Anular ingreso"),
y en la actividad en vivo el botón ↶ de cada fila. Con un clic, sin preguntar:

- El ingreso queda como **Anulado**: no le cuenta como día usado de la semana ni en los números del día, y queda quién
  lo anuló y cuándo (se ve en el historial del socio). Desaparece de la actividad en vivo y del aviso de la barra.
- Si fue un reconocimiento facial que se había guardado como lectura reciente, **esa lectura se borra** y el servicio
  recarga la galería: la cámara no aprende del error.
- El servicio se entera (encabezado `X-Summit-Olvidar`) y deja de tomar a ese socio como "el que recién pasó": si la
  persona **sale de cuadro un momento** (`salir_de_cuadro_s`, 1 segundo sin nadie) y vuelve, la registra de nuevo, sin
  esperar el minuto de `pausa_socio_s`. Mientras siga enfrente no: si la cámara se equivocó, insistiría con el error.
- De los socios, solo ingresos del día. Después se carga el DNI de la persona correcta, como siempre.

## Calibración del umbral

```powershell
.\.venv\Scripts\python calibracion.py --desde 2026-12-01
```

No cambia nada solo: es un informe. Si conviene mover un umbral, se cambia en `config.local.json` y se reinicia el
programa de la cámara.

Lee `datos/registro_prototipo.csv` (lo escriben `prototipo.py` y `servicio.py`: solo puntajes). Ahí queda una línea
por cada reconocimiento y otra por cada persona que se fue **sin respuesta**: a recepción nunca se le avisa que alguien
no es socio, esas líneas son solo para calibrar. Revisa los dos umbrales:

- **`umbral_acceso`** (el promedio): el hueco entre los reconocidos y el mejor promedio de las personas sin respuesta,
  y si el umbral queda dentro.
- **`umbral_inmediato`** (un solo cuadro): cuántos socios entraron en un cuadro y lo más alto que sacó en un solo cuadro
  alguien sin respuesta. Si quedó a menos de 0,05 del umbral, avisa.

Con menos de 30 respuestas por grupo es orientativo: lo útil es correrlo después de una o dos semanas de uso con la
cámara del gimnasio. Las personas sin respuesta pueden ser socios que la cámara no reconoció, y los errores
confirmados son los ingresos anulados en SUMMIT. Si los grupos se superponen, primero hay que revisar las altas
(repetirlas con buena luz), no el umbral.

## Instalación (PowerShell, desde esta carpeta)

```powershell
py -3.12 -m venv .venv
.\.venv\Scripts\python -m pip install -r requirements.txt
.\.venv\Scripts\python instalar_openvino.py
.\.venv\Scripts\python descargar_modelos.py
```

- `instalar_openvino.py` instala OpenVINO 2026.4.1 sin dependencias (así no trae `openvino-telemetry`) y le borra lo
  que no usa: de 248 MB quedan 69 (el motor, el módulo del procesador, el lector de su formato y las DLL de hilos). Da
  los mismos vectores que el paquete completo.
- `descargar_modelos.py` baja los tres modelos y verifica su sha256 contra los que se probaron.

## Prototipo sin SUMMIT (fase 1)

```powershell
.\.venv\Scripts\python enrolar.py --id 1 --nombre "Nombre Apellido"
.\.venv\Scripts\python prototipo.py
```

- **Alta** (`enrolar.py`): 5 capturas, todas de frente. Cada una se toma sola cuando la cara está cerca, bien de
  frente, quieta y nítida, con una pausa corta entre una y otra. Cada captura tiene que parecerse a todas las
  anteriores (similitud de 0,60 o más, `consistencia_alta_min`): si sale distinta (poca luz, movida, alguien que se
  cruzó) se descarta y se vuelve a tomar en el momento, y si fallan varias seguidas se empieza de nuevo. Una
  referencia floja hace que después se rechace al socio: en la prueba del 19/11 un alta con capturas de 0,43 a 0,61
  entre sí rechazó dos veces a la persona enrolada; con capturas de 0,83 a 0,90 la reconoció con 0,91. Avisa también
  si el nuevo socio se parece mucho a otro ya enrolado. `--reemplazar` vuelve a enrolar (y borra las lecturas recientes), `--listar` muestra la galería y
  `--borrar ID` elimina todos los vectores del socio.
- **Reconocimiento** (`prototipo.py`): recuadro gris (acomodándose), amarillo (escaneando) o verde (reconocido),
  con el puntaje, el margen y los ms por etapa. Si no reconoce a nadie, sigue escaneando sin responder. Cada
  respuesta, y cada persona que se fue sin que se la reconociera, queda en `datos/registro_prototipo.csv` (solo
  puntajes) para calibrar los umbrales. Salir: Esc.
- **Medición** (`benchmark.py`): ms por etapa y memoria. `--procesadores 4` limita el proceso a 4 procesadores
  lógicos y `--sin-camara` usa cuadros sintéticos. El resultado queda en `resultados/`.
- **Tests**: `.\.venv\Scripts\python -m unittest discover -s tests -t .`

La cámara la puede usar un solo programa a la vez: con el prototipo abierto, el navegador no la puede abrir.

## Cómo decide

1. YuNet busca caras en cada cuadro y se queda con la más grande, la de la persona más cerca.
2. Solo escanea si la cara mide al menos 120 px de ancho, está de frente, quieta, nítida y con buena luz.
3. Durante el escaneo compara cada cuadro contra todos los socios. El puntaje de un socio es el de su plantilla
   más parecida. Cada cara pasa por SFace y por Intel-0095, y el puntaje es el promedio de los dos: se equivocan en
   casos distintos, y juntos reconocen más socios con el mismo riesgo (en LFW con 1.680 socios, 97,0 % contra 95,0 % de
   SFace solo; `comparacion-modelos-faciales`, informe, "Tercera ronda"). El **truco del espejo** (`espejo`: cada
   modelo ve la cara derecha y espejada, y se promedian) está apagado: con los dos modelos casi no suma (97,0 a
   97,2 %) y SFace tarda el doble. Se prende con `{"espejo": true}`.
4. **No hay tiempo mínimo ni máximo.** Responde en cuanto está seguro:
   - **Puntaje alto:** si un solo cuadro supera 0,72 (`umbral_inmediato`) y le saca 0,08 al segundo, responde en el
     acto, con el primer cuadro.
   - **Puntaje medio:** si no, promedia los cuadros del último segundo (`ventana_s`). Responde en cuanto ese promedio
     supera 0,44 (`umbral_acceso`), con al menos 4 cuadros, si el elegido salió primero en la mayoría y le saca 0,08
     al segundo.
5. **Si no está seguro, no responde nada** y sigue escaneando mientras la persona esté enfrente. A recepción no le
   llega ningún aviso: sin ficha quiere decir que no es socio (o que la cámara no lo distingue), y se le pide el DNI.
   Cuando la persona se va, queda en el registro local como "sin respuesta", con el mejor promedio y el mejor
   cuadro suelto que alcanzó, para calibrar (ver "Calibración del umbral"). Solo si se la llegó a escanear al menos 4
   cuadros: un vistazo de alguien que pasa por delante no se anota.
6. Después de cada respuesta descansa 1 s sin escanear (`espera_tras_respuesta_s`). Una misma persona no se registra
   dos veces en 60 s. No es un bloqueo: más tarde (o si sigue enfrente) cuenta como un ingreso nuevo.
7. **Galería que se actualiza:** cada lectura sin dudas se guarda como vector (no como foto) entre las "recientes"
   del socio, y la nueva reemplaza a la más vieja (se guardan 5; `recientes_max` en la configuración). Para que un
   error no se refuerce solo, una lectura entra solo si:
   - fue un reconocimiento nuevo (no la misma persona parada enfrente),
   - su puntaje supera 0,53 (`umbral_galeria`, más alto que el de acceso),
   - y se parece a las capturas del alta, no solo a otras lecturas recientes.
8. **El alta se renueva despacio** (lo hace SUMMIT, `RenovacionAlta`, una vez por día y al arrancar), para seguir a la
   persona cuando la cara cambia con los años sin rehacer el alta. Una lectura reciente pasa a ser parte del alta, y
   se va la captura más vieja, solo si:
   - pasó un mes desde el alta o desde la última renovación (como mucho una captura por mes);
   - no le anularon ningún ingreso por la cámara en los últimos 30 días;
   - la lectura tiene puntaje 0,65 o más y al menos 2 días (ese ingreso ya no se puede anular);
   - hay lecturas de 3 días distintos o más, y esta se parece a las de los otros días (0,60 en promedio) y al alta
     de ahora (0,53).

   Las 2 primeras capturas originales del alta no se reemplazan nunca. Reduce el riesgo de que un error que nadie
   anuló (por ejemplo, un hermano parecido tomado por el socio) termine en el alta, pero no lo elimina: por eso es
   lento. Los valores están en `application.properties` (`summit.facial.renovacion.*`; `activa=false` la apaga). La
   ficha de la persona dice cuántas capturas se renovaron y cuándo. Un alta nueva desde el panel borra todo, también
   las renovadas.

Todos los valores están en `facial/config.py`. Para cambiarlos sin tocar el código se usa un `config.local.json` con
solo las claves a reemplazar, por ejemplo `{"umbral_acceso": 0.5}`. **Los umbrales se calibran con la cámara
definitiva:** los que salgan de la cámara de una notebook no sirven para otra. Los de ahora salen de traducir los que
se usaban con SFace solo (0,70, 0,45, 0,55 y 0,40) al valor que da el mismo riesgo con los dos modelos juntos, en LFW
(`comparacion-modelos-faciales/scripts/umbrales_union.py`).

### Cambio de reconocedor (23/11/2026): hay que rehacer las altas

Hasta el 23/11/2026 el reconocimiento era solo SFace (vectores de 128 números). Esos vectores no se pueden comparar
con los nuevos: quedan en la base (la migración V7 agrandó la columna), pero el servicio los ignora, y ese socio
entra con el DNI hasta que se le rehace el alta (que borra los viejos). En la ficha del socio, *Ingreso facial* avisa
"Su alta facial es del reconocimiento anterior", y `logs\camara.log` lista al arrancar a los socios en esa situación.
En el prototipo (`datos/galeria_prototipo.json`) pasa lo mismo: `enrolar.py --id N --reemplazar`.

## Modelos

| Archivo | Origen | Licencia | sha256 |
|---|---|---|---|
| `face_detection_yunet_2023mar.onnx` (227 KB) | opencv_zoo/models/face_detection_yunet | MIT (`modelos/LICENSE-yunet.txt`) | `8f2383e4…52fa4` |
| `face_recognition_sface_2021dec.onnx` (36,9 MB) | opencv_zoo/models/face_recognition_sface | Apache 2.0 (`modelos/LICENSE-sface.txt`) | `0ba9fbfa…c34e79` |
| `face-reidentification-retail-0095.xml` (232 KB) y `.bin` (4,2 MB) | Open Model Zoo de Intel (2023.0, FP32) | Apache 2.0 (`modelos/LICENSE-intel-0095.txt`) | `6cf60c34…8a80c3` y `21319b95…94edd62` |

## Mediciones (19/11/2026, notebook de desarrollo)

AMD Ryzen 7 8845HS, OpenCV 5.1.0, 2 hilos de OpenCV, YuNet a 320 px y una galería sintética de 1.000 socios × 10
vectores. **No es la PC objetivo:** esta CPU es bastante más rápida que una i3 de 8.ª generación.

| Etapa | Toda la CPU | Limitado a 4 procesadores lógicos |
|---|---:|---:|
| Detección (YuNet) | 5,9 ms | 7,0 ms |
| Vector (SFace) | 24,0 ms | 36,1 ms |
| Búsqueda (10.000 vectores) | 0,5 ms | 0,6 ms |
| Memoria del proceso (pico) | 155 MB | 176 MB con la cámara |

- Con OpenCV 4.12 SFace tardó 47 ms y YuNet 8 ms en la misma PC, con los mismos vectores: por eso se usa 5.1.
- Webcam integrada: 29 cuadros por segundo con MSMF y 10 con DirectShow. Por eso MSMF es el valor por defecto.
- Sin nadie enfrente, el hilo de reconocimiento se limita a 15 cuadros por segundo para dejar CPU a SUMMIT.

### Con SFace + Intel-0095 (23/11/2026, misma notebook, limitada a 4 procesadores lógicos, cuadros sintéticos)

La notebook andaba más lenta que el 19/11 (SFace solo tardó 36 ms en vez de 28 a la mañana del mismo día), así que se
comparó todo en la misma tanda:

| Etapa | SFace solo | SFace + Intel-0095 |
|---|---:|---:|
| Detección (YuNet) | 8,0 ms | 5,7 a 7,3 ms |
| Vector | 36,5 ms | 42,8 a 43,5 ms (SFace 35,7 + Intel 7,1) |
| Búsqueda (10.000 vectores) | 0,5 ms (a la mañana, 128 valores) | 1,9 ms (384 valores) |
| Cuadro escaneado completo | 44,5 ms | 48,5 a 52,7 ms (19 a 20 por segundo) |
| Memoria del proceso (pico) | 152 MB | 195 MB; 226 MB con la galería de 10.000 vectores |

`resultados/benchmark-2026-11-23_19-04-32-sin-camara-4proc.md`. Intel agrega unos 5 a 7 ms por cuadro (alrededor de
un 12 %) y unos 45 a 70 MB de memoria, lejos del límite de 500 MB.
