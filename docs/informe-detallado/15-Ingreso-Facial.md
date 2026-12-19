# 15 - Ingreso por Reconocimiento Facial (Cámara, Backend y Panel)

Este documento detalla el **ingreso por reconocimiento facial** de **SUMMIT**: el programa de la cámara de recepción (`summit-facial`, en Python), la parte del backend que guarda los vectores cifrados y aplica las reglas de ingreso, y las pantallas del panel que muestran la ficha, hacen el alta facial y anulan un ingreso mal reconocido. Con la cámara entran los **socios** (las mismas reglas que con el DNI) y los **profesores** (la cámara marca la entrada o la salida de su turno). Recepción y los administradores siguen marcando con el DNI.

---

## 1. Explicación de Relaciones del Área (Arquitectura Punta a Punta)

Todo corre en la PC de recepción, sin internet y sin placa de video. La cámara **identifica** y el backend **autoriza**: el programa de la cámara solo dice "creo que es este socio, con esta nota"; el backend decide si puede pasar con las mismas reglas que el DNI y lo registra.

### Flujo Integral Backend + Frontend

1. **Alta facial (con consentimiento).** Al registrar un socio nuevo (*Nuevo socio*, sección "Ingreso facial": se hace apenas el socio queda guardado, antes del cobro), desde la ficha del socio (*Membresía > Ingreso facial*) o, para un profesor, desde *Gestión de personal > Equipo* (solo el administrador), el panel pide el alta con `POST /api/facial/socios/{id}/alta`. Sin el tilde de consentimiento por escrito no empieza. El backend crea un **pedido** en memoria (`PedidosCamara`); el programa de la cámara lo toma (`GET /api/facial/dispositivo/pedido`), saca 5 capturas de frente parejas entre sí y devuelve los vectores (`POST /dispositivo/pedidos/{id}/alta`). El backend los cifra y los guarda (`plantillas_faciales`, tipo `ALTA`) y registra el consentimiento (`consentimientos_biometricos`). Si la cara se parece a la de otra persona ya enrolada, el resultado lleva un aviso.
2. **Reconocimiento.** El programa de la cámara carga los vectores de todos (`GET /dispositivo/plantillas`, descifrados), mira la cámara, encuentra la cara (YuNet), la convierte en 384 números (SFace + Intel face-reidentification-retail-0095) y la compara con todos. Cuando está seguro avisa `POST /dispositivo/ingreso` con el id y la nota.
3. **Reglas y registro.** `ReconocimientoFacialService.ingreso` llama a `AsistenciaService.verificarAccesoFacial`: a un socio le aplica las reglas de siempre (cuenta, congelamiento, cuota, días del plan, apto médico) y registra el intento en `logs_asistencia` con `metodo = FACIAL` y el puntaje; a un profesor le marca la entrada o la salida (`AsistenciaPersonalService.ficharPorCamara`). Si la lectura fue clara, la guarda como **reciente** (se guardan las últimas 5).
4. **Ficha en recepción.** El backend publica el evento después de guardar (`EventosFaciales`, `AvisosIngreso`): el panel, que tiene una consulta abierta (`GET /api/facial/eventos?espera=…`), muestra la ficha al instante con el botón **"No es esta persona: anular"**, y la barra superior muestra el aviso del ingreso.
5. **Anular.** `POST /api/asistencia/ingresos/{idLog}/anular` pasa el ingreso a `ANULADO` (no cuenta como día), borra la lectura que salió de él y le avisa a la cámara que puede volver a registrar a esa persona (`X-Summit-Olvidar`). Para un profesor, deshace el paso dentro de los 15 minutos.
6. **Renovación lenta del alta.** `RenovacionAlta` corre una vez por día (y al arrancar) y, si se cumplen varias condiciones, cambia una captura del alta por una lectura reciente: como mucho una por mes y nunca las 2 primeras originales.
7. **Baja.** Al dar de baja a un socio, desactivar a un profesor o retirar el consentimiento (`DELETE /api/facial/socios/{id}`), se borran todos sus vectores y el consentimiento queda como retirado.

### Diagrama de Arquitectura y Relaciones del Módulo

```mermaid
graph LR
    subgraph PC["PC de recepción (sin internet)"]
        CAM["Webcam"] --> SF["summit-facial (Python)\nYuNet + SFace + Intel"]
        SF -- "X-Summit-Dispositivo\n/api/facial/dispositivo/**" --> BE["Backend Spring Boot\nReconocimientoFacialService"]
        BE --> DB[("MySQL\nplantillas_faciales (cifradas)\nconsentimientos_biometricos\nlogs_asistencia")]
        BE -- "eventos (consulta abierta)" --> PANEL["Panel React\nControlAcceso, AvisoIngresos"]
        PANEL -- "alta, anular, botón de la cámara" --> BE
    end
```

---

## 2. Análisis Detallado Archivo por Archivo: Backend

### 2.1. [`PlantillaFacial.java`](../../summit-backend/src/main/java/com/summit/backend/model/PlantillaFacial.java) y [`TipoPlantillaFacial.java`](../../summit-backend/src/main/java/com/summit/backend/model/TipoPlantillaFacial.java)

Tabla `plantillas_faciales`. Cada fila es un vector de una persona: `tipo` (`ALTA` = capturas del alta, `RECIENTE` = lectura de un ingreso), `vectorCifrado` (1.564 bytes: IV + vector + etiqueta de AES-GCM), `puntaje` (de las lecturas), `log` (el ingreso del que salió; anular ese ingreso borra la lectura), `renovada` (la captura del alta salió de una lectura) y `fechaCreacion`. No es una foto y no se puede volver a armar la cara, pero identifica a la persona: es dato biométrico.

### 2.2. [`ConsentimientoBiometrico.java`](../../summit-backend/src/main/java/com/summit/backend/model/ConsentimientoBiometrico.java)

Tabla `consentimientos_biometricos` (V8): una fila por alta facial con `fecha`, `registradoPor`, `fechaRetiro` y `retiradoPor`. El vigente es el que no tiene fecha de retiro. Su repositorio ([`ConsentimientoBiometricoRepository`](../../summit-backend/src/main/java/com/summit/backend/repository/ConsentimientoBiometricoRepository.java)) busca el vigente y los abiertos de una persona.

### 2.3. [`PlantillaFacialRepository.java`](../../summit-backend/src/main/java/com/summit/backend/repository/PlantillaFacialRepository.java)

- `findAllByOrderByUsuarioIdUsuarioAscIdPlantillaAsc()` (con `@EntityGraph` del usuario): la galería entera para la cámara.
- `borrarDelSocio(id)` y `borrarDelIngreso(idLog)`: baja de la persona y anulación de un ingreso.
- `cantidadYUltimoId()`: la **versión** de la galería (`cantidad-últimoId`). Cambia con cualquier alta, baja, lectura o renovación; la cámara la consulta cada pocos segundos para saber si tiene que recargar.
- `usuariosEnrolados()`: las personas a revisar en la renovación del alta.

### 2.4. [`ConfiguracionFacial.java`](../../summit-backend/src/main/java/com/summit/backend/service/facial/ConfiguracionFacial.java)

Lee `FACIAL_TOKEN` (con el que se identifica el programa de la cámara, 32 caracteres o más) y `FACIAL_CLAVE` (clave AES de 256 bits en base64) de `application-local.properties`. Sin alguna de las dos, el ingreso facial queda apagado y el resto anda igual; una clave mal formada frena el arranque. `tokenValido` compara en tiempo constante. `recientesMax` (5) fija cuántas lecturas se guardan por persona.

### 2.5. [`CifradoFacial.java`](../../summit-backend/src/main/java/com/summit/backend/service/facial/CifradoFacial.java)

- `cifrar(vector, idUsuario)` / `descifrar(guardado, idUsuario)`: AES-256-GCM con un IV al azar por vector y el **id de la persona como dato autenticado**: un vector copiado a la fila de otra persona no se descifra.
- `leerVector(base64)`: valida lo que manda la cámara (384 números finitos, normalizados).
- `vigente(guardado)`: distingue por el tamaño los vectores del reconocedor actual (1.564 bytes) de los de antes de la V7 (solo SFace, 540 bytes), que la cámara ignora.

### 2.6. [`EventosFaciales.java`](../../summit-backend/src/main/java/com/summit/backend/service/facial/EventosFaciales.java)

Estado en memoria de la cámara y cola de eventos para el panel.

- `publicar(tipo, datos)` / `desde(seq)` / `esperar(seq, espera)`: eventos con número de secuencia; `esperar` deja la consulta del panel abierta hasta 25 s y la despierta en cuanto hay algo (por eso la ficha aparece en milisegundos).
- `actualizarEstado(fase, mensaje)`: lo que avisa la cámara (`SIN_ROSTRO`, `ESCANEANDO`, `APAGADA`, `SIN_CAMARA`, `FALLA`…).
- `encender`, `prestar`/`devolver` (la ventana "Foto del socio" la toma prestada 60 s, renovables), `arrancado`.
- `olvidar(id)` / `tomarOlvidados()`: personas a las que recepción les anuló un ingreso; viajan a la cámara en el encabezado `X-Summit-Olvidar`.
- `estado()` arma el **botón de la cámara** (`Boton`): `PRENDIDA`, `PRENDIENDO`, `APAGANDO`, `APAGADA`, `SIN_CAMARA`, `SIN_SERVICIO`, `PRESTADA`, `ALTA` y `FALLA` ("El reconocimiento falla", si la cámara da error en cada imagen).

### 2.7. [`PedidosCamara.java`](../../summit-backend/src/main/java/com/summit/backend/service/facial/PedidosCamara.java)

Pedidos del panel a la cámara, de a uno (hoy, el alta facial). Guarda quién lo pidió, si la mejor captura queda como foto del socio, el progreso ("Captura 3 de 5") y el resultado con su aviso y `conFoto` (si la foto efectivamente se guardó: el panel lo usa para refrescar la foto y para la pantalla final de *Nuevo socio*). Vence si la cámara no lo toma o no lo termina a tiempo.

### 2.8. [`ArranqueCamara.java`](../../summit-backend/src/main/java/com/summit/backend/service/facial/ArranqueCamara.java)

Si el programa de la cámara está cerrado, el botón del panel lo abre: en el gimnasio corre la tarea de Windows **"SUMMIT - Camara"** (`summit.facial.tarea-servicio`; el instalador le da permiso al servicio del backend); en desarrollo lo lanza directamente desde la carpeta de `summit-facial` (`carpeta-servicio`).

### 2.9. [`ReconocimientoFacialService.java`](../../summit-backend/src/main/java/com/summit/backend/service/facial/ReconocimientoFacialService.java)

El centro del módulo.

- `galeria()` y `version()`: lo que la cámara carga y cuándo recargar.
- `ingreso(idUsuario, puntaje, vectorReciente)`: sin una transacción que lo abarque todo, a propósito. Aplica las reglas (`verificarAccesoFacial`), guarda la lectura en su propia transacción (si falla, el ingreso igual queda), y recién con todo guardado publica el evento y el aviso. Devuelve la ficha, si la lectura se guardó y la versión de la galería **antes y después**: la cámara adopta la nueva solo si tenía la de antes (si no, recarga). Un profesor que vuelve a pasar enseguida no genera registro ni aviso.
- `pedirAlta(id, consentimiento, usarComoFoto, emailQuien)` y `completarAlta(idPedido, vectores, foto, parecidos)`: el alta desde el panel. Valida el rol (socio o profesor; de un profesor solo el ADMIN, `AccessDeniedException` si no), reemplaza todos los vectores de la persona, registra el consentimiento con quién lo hizo y, si se pidió, guarda la foto. Con la cámara apagada también anda: el programa la prende solo para el alta.
- `enrolar(dni, vectores, consentimiento)`: el alta desde la PC de la cámara (`enrolar.py`), solo socios.
- `disponibilidad()`: si el ingreso facial está prendido y se le puede pedir un alta a la cámara ahora, o por qué no, sin ninguna persona (lo pregunta *Nuevo socio* antes de que el socio exista). `estadoSocio` usa lo mismo.
- `estadoSocio(id)`: lo que muestra la ficha (enrolado, capturas, lecturas, consentimiento y quién lo registró, alta del reconocedor anterior, capturas renovadas y la última renovación, y si se le puede pedir el alta a la cámara o por qué no).
- `borrarDatosFaciales(id, emailQuien)`: borra los vectores y deja el consentimiento como retirado. Lo llaman también la baja del socio y la desactivación del profesor.
- `prestarCamara`, `devolverCamara`, `encenderCamara`: el botón de la cámara y la foto del socio.

### 2.10. [`RenovacionAlta.java`](../../summit-backend/src/main/java/com/summit/backend/service/facial/RenovacionAlta.java)

Renovación lenta del alta, para que la cámara siga a la persona cuando la cara cambia con los años sin rehacer el alta. `@Scheduled` a las 3:30 y también al arrancar (`ApplicationReadyEvent`); cada persona en su transacción. Cambia **una** captura del alta por una lectura reciente solo si:

- pasaron `cada-dias` (30) desde el alta o la última renovación;
- no hubo ingresos por la cámara anulados en `sin-anulaciones-dias` (30);
- hay lecturas de `dias-distintos` (3) días o más;
- la lectura tiene `puntaje-min` (0,65) o más y `espera-dias` (2) o más, se parece a las de los otros días (`consistencia-min`, 0,60 en promedio) y al alta de ahora (`parecido-alta-min`, 0,53).

Las `fijas` (2) primeras capturas originales no se reemplazan nunca; se va la más vieja de las demás. La captura nueva es una fila nueva (`renovada = true`), así cambia la versión y la cámara recarga. Devuelve un `Resultado` (`RENOVADA`, `ESPERA`, `ANULACION_RECIENTE`, `POCOS_DIAS`, `SIN_LECTURA`, `SIN_LUGAR`, `SIN_ALTA`). Valores en `summit.facial.renovacion.*`.

### 2.11. [`DispositivoFacialFilter.java`](../../summit-backend/src/main/java/com/summit/backend/security/DispositivoFacialFilter.java)

Identifica al programa de la cámara en `/api/facial/dispositivo/**` por el encabezado `X-Summit-Dispositivo` (el `FACIAL_TOKEN`) y le da el rol `DISPOSITIVO_FACIAL`, que solo sirve para esas rutas. En las respuestas agrega `X-Summit-Camara` (si la quieren prendida, apagada o prestada) y `X-Summit-Olvidar`. `RateLimitingFilter` le da su propia categoría (`dispositivo`, 600 pedidos por minuto), separada de la del panel.

**Solo desde esta PC** (desde el 27/11): además del token, `desdeEstaPc(request)` exige que el pedido venga de la misma máquina (`InetAddress.getByName(ip).isLoopbackAddress()`: 127.0.0.1 o ::1; sin IP, no). Si no, responde `403` "El servicio de la cámara solo se puede conectar desde la PC del backend", aunque traiga el token. El programa de la cámara corre al lado del backend y le habla por 127.0.0.1, así que no le afecta; detrás de Caddy la IP es la del cliente real, y además Caddy responde `404` a `/api/facial/dispositivo/*` (14B). Lo encontró la auditoría complementaria: `config.local.json`, que tiene el token, lo puede leer el usuario de Windows de recepción, y con él, desde otra PC de la red, se podían bajar los vectores de todos y registrar ingresos. Lo prueba `DispositivoDesdeEstaPcTest`.

### 2.12. Controladores

#### [`FacialDispositivoController.java`](../../summit-backend/src/main/java/com/summit/backend/controller/FacialDispositivoController.java) (`/api/facial/dispositivo`, solo la cámara)

| Método | Ruta | Para qué |
|---|---|---|
| GET | `/plantillas`, `/version` | Galería descifrada y su versión |
| POST | `/ingreso` | Ingreso reconocido (id, puntaje, lectura opcional) |
| POST | `/estado` | Fase y mensaje de la cámara |
| GET | `/pedido` | Pedido del panel pendiente (alta) |
| POST | `/pedidos/{id}/progreso`, `/pedidos/{id}/alta`, `/pedidos/{id}/error` | Avance, resultado (vectores, foto, parecidos) o error del alta |
| POST | `/alta` | Alta desde la PC de la cámara (`enrolar.py`, por DNI) |

#### [`FacialController.java`](../../summit-backend/src/main/java/com/summit/backend/controller/FacialController.java) (`/api/facial`, personal)

| Método | Ruta | Para qué |
|---|---|---|
| GET | `/eventos?desde=&espera=` | Fichas de la cámara (consulta abierta) |
| POST | `/camara` | Prender o apagar la cámara |
| POST / DELETE | `/camara/prestamo` | Tomar o devolver la cámara para la foto del socio |
| GET | `/disponibilidad` | Si se puede hacer un alta ahora (para *Nuevo socio*, sin persona todavía) |
| GET | `/socios/{id}` | Estado del ingreso facial de la persona |
| POST | `/socios/{id}/alta` | Pedir el alta (consentimiento obligatorio) |
| GET / DELETE | `/pedidos/{id}` | Seguir o cancelar el alta |
| DELETE | `/socios/{id}` | Borrar los datos faciales (retira el consentimiento) |

#### En [`AsistenciaController.java`](../../summit-backend/src/main/java/com/summit/backend/controller/AsistenciaController.java)

- `POST /api/asistencia/ingresos/{idLog}/anular`: anula un ingreso de hoy de un socio (`AsistenciaService.anularIngreso`) o el último paso por la cámara de un profesor dentro de los 15 minutos (`AsistenciaPersonalService.anularPasoDeCamara`).
- `GET /api/asistencia/avisos?desde=&espera=`: aviso de cada ingreso (DNI o cámara) para la barra del panel ([`AvisosIngreso`](../../summit-backend/src/main/java/com/summit/backend/service/AvisosIngreso.java), también con consulta abierta).

### 2.13. Migraciones

`V5__ingreso_facial.sql` (tabla de vectores, `logs_asistencia.metodo` y `puntaje_facial`), `V6__Anular_ingresos.java` (resultado `ANULADO` y quién/cuándo/por qué), `V7__vector_facial_sface_intel.sql` (vectores de 384 números), `V8__ingreso_facial_profesores.sql` (tabla de consentimientos) y `V11__renovacion_alta_facial.sql` (columna `renovada`).

---

## 3. Análisis Detallado Archivo por Archivo: Panel (Frontend)

### 3.1. [`services/facial.js`](../../summit-frontend/src/services/facial.js)

Llamadas a `/api/facial`: `estadoFacialSocio`, `disponibilidadFacial`, `pedirAltaFacial`, `cancelarPedidoCamara`, `borrarDatosFaciales`, `estadoCamara`, `encenderCamara`, `prestarCamara`/`devolverCamara`, ayudas como `camaraPrendida`, `camaraLibre` y `pedidoTerminado`, y dos hooks: `useEventosFaciales` (sigue los eventos de la cámara con una consulta abierta, `consultarSinParar` de `services/api.js`, que se pausa con la pestaña oculta para no ocupar las conexiones del navegador) y `usePedidoCamara` (sigue el avance de un alta).

### 3.2. [`ControlAcceso.jsx`](../../summit-frontend/src/components/ControlAcceso.jsx)

Cuando llega un evento de la cámara muestra la misma ficha que con el DNI (con el cartel grande "Puede pasar" / "No puede pasar" y el pitido, que suena aunque la ficha no se muestre: ver 07B), con "Reconocimiento facial", el cartel "compará la foto con la persona" y **"No es esta persona: anular"**. El **botón de la cámara** muestra el estado (verde prendida, rojo apagada, titila mientras cambia; "El reconocimiento falla" si el programa da error) y la prende o apaga. Con un profesor muestra su entrada o salida ([`FichaPersonal.jsx`](../../summit-frontend/src/components/asistencia/FichaPersonal.jsx), con su botón para anular).

### 3.3. [`IngresoFacialSocio.jsx`](../../summit-frontend/src/components/socios/IngresoFacialSocio.jsx)

El bloque "Ingreso facial" de la ficha del socio (y, con la prop `profesor`, del profesor en el equipo): estado (capturas, lecturas, consentimiento y quién lo registró, capturas renovadas), formulario del alta con el tilde de consentimiento y "usar como foto del socio" (no para profesores), progreso del alta, aviso de parecido con otra persona y "Borrar datos faciales". El tilde y el progreso son las piezas compartidas de `AltaFacial.jsx`.

### 3.3.1. [`AltaFacial.jsx`](../../summit-frontend/src/components/socios/AltaFacial.jsx) (desde el 15/12)

El alta facial dentro de *Nuevo socio* y las piezas que comparte con la ficha:

- `ConsentimientoFacial` (el tilde con el texto de la Ley 25.326) y `ProgresoAltaFacial` (mensaje de la cámara y una barrita por captura).
- `useDisponibilidadFacial(pausada)`: pregunta `GET /api/facial/disponibilidad` al abrir la pantalla y, si no hay cámara, cada 10 segundos (o con "Revisar"). No pregunta mientras la ventana de la foto tiene la cámara prestada.
- `SeccionIngresoFacial`: la sección "Ingreso facial (opcional)" del formulario. Si el ingreso facial está apagado en el gimnasio no se muestra; sin cámara, muestra el motivo y no deja tildar el consentimiento. Con el tilde, ofrece usar la mejor captura como foto (si no se sacó una).
- `VentanaAltaFacial`: se abre apenas el socio queda guardado y pide el alta sola (el consentimiento ya se tildó). Muestra el progreso; si sale bien se cierra y sigue al cobro; si la cara se parece a la de otra persona enrolada, lo muestra antes de seguir (puede ser alguien que ya tenía cuenta). Si falla o se cancela: "Reintentar" o "Seguir sin ingreso facial". Cerrarla cancela el pedido a la cámara; el socio ya quedó registrado y entra con el DNI.

### 3.4. [`AvisoIngresos.jsx`](../../summit-frontend/src/components/AvisoIngresos.jsx)

Reemplaza a la campanita de la barra superior: un aviso verde (puede pasar) o rojo (no) por cada ingreso, por DNI o por la cámara, con su historial. Sigue `GET /api/asistencia/avisos` con consulta abierta.

### 3.5. Otros puntos del panel

- [`CapturaFoto.jsx`](../../summit-frontend/src/components/socios/CapturaFoto.jsx): para sacar la foto del socio le pide prestada la cámara al programa y la usa en vivo en el navegador.
- [`NuevoSocio.jsx`](../../summit-frontend/src/pages/NuevoSocio.jsx): la sección "Ingreso facial" del formulario y, al registrar, la ventana del alta antes del cobro; la pantalla final dice si quedó listo, si no se hizo (con "Hacer el alta facial" para reintentarlo ahí) o si el socio no lo eligió (capítulo 03B).
- [`AjustesEquipo.jsx`](../../summit-frontend/src/pages/AjustesEquipo.jsx): botón de la cara para el alta facial de un profesor (solo ADMIN); al desactivar a alguien avisa que se borran sus datos faciales.
- [`Dashboard.jsx`](../../summit-frontend/src/pages/Dashboard.jsx): la actividad en vivo muestra con un ícono cómo entró cada uno (la cara o la tarjeta del DNI) y el botón ↶ para anular.

---

## 4. Programa de la Cámara: [`summit-facial/`](../../summit-facial)

Python 3.12, OpenCV 5.1, NumPy y un OpenVINO recortado (69 MB) para el modelo de Intel. Corre sin ventana (`pythonw`), en la sesión de recepción. Los modelos se bajan con `descargar_modelos.py` (verificados por SHA-256) y no van al repositorio, igual que los registros y `config.local.json`.

| Archivo | Para qué |
|---|---|
| `servicio.py` | Programa principal: abre la cámara (y la suelta si la apagan, la prestan o el backend no responde), arranca el motor, atiende los pedidos de alta, reintenta los ingresos no avisados y vuelve a arrancar el motor si se detiene. Una sola instancia (puerto local 47811). |
| `facial/camara.py` | Abre la cámara (MSMF en Windows) y reintenta cada 10 s si no responde. |
| `facial/vision.py` | `Detector` (YuNet: cara y 5 puntos), filtros de calidad (tamaño, de frente, quieta, nítida, con luz), alineación y `Reconocedor` (SFace 128 + Intel 256, cada uno normalizado, juntos 384 números); `Buscador` compara contra todos (máximo por persona). |
| `facial/decision.py` | Cuándo responde: un cuadro con 0,72 o más y 0,08 de ventaja sobre el segundo, **o** el promedio del último segundo con 0,44 o más, al menos 4 cuadros, el mismo primero en el 60 % y 0,08 de ventaja. Sin límite de tiempo: si nunca está seguro no responde (para recepción, sin ficha = pedir el DNI). Una misma persona no se registra dos veces en 60 s. |
| `facial/motor.py` | Hilo de reconocimiento: cuadro a cuadro, decide, avisa y anota el registro de calibración. Un error en un cuadro no lo detiene; si se repite 20 veces seguidas avisa `FALLA`. |
| `facial/galeria.py` | Reglas de las lecturas recientes: se guarda una lectura solo si fue un reconocimiento nuevo, con 0,53 o más y parecida a las capturas del alta. |
| `facial/summit.py` | Cliente del backend (`ClienteSummit`), galería en memoria (`GaleriaSummit`) y `PuenteSummit`: avisa los ingresos (y los reintenta 15 s si el backend no responde), el estado (como mucho cada 0,5 s) y recarga la galería cuando cambia la versión. |
| `facial/alta.py` y `facial/pedidos.py` | Alta de 5 capturas de frente, cada una parecida a las anteriores (0,60 o más); busca personas parecidas ya enroladas; atiende el pedido del panel. |
| `facial/config.py` | Todos los umbrales y tiempos; `config.local.json` reemplaza los que se quieran cambiar. |
| `facial/registro.py` | `RegistroDiario`: como el programa corre sin consola, lo que imprime va a `logs\camara.log`, **un archivo por día** (al cambiar el día se guarda como `camara.log.AAAA-MM-DD`) que se conserva **30 días**. Anota el **número de socio, no el nombre** (el registro es texto plano en la PC). Hasta el 27/11 se cortaba por tamaño (5 MB) y llegaba a guardar meses con nombres; `actualizar.ps1` borra el `camara.log.1` viejo. |
| `enrolar.py`, `prototipo.py`, `benchmark.py`, `calibracion.py` | Alta desde la PC de la cámara, prueba con ventana, medición de velocidad e informe de calibración de los umbrales con el registro de puntajes. |
| `instalar_openvino.py` | Instala OpenVINO sin dependencias y lo recorta a lo necesario. |

**Precisión medida** (LFW, 1.680 "socios" simulados, dejando pasar 1 de cada 100 desconocidos): SFace solo reconocía al 95,0 %; SFace + Intel al **97,0 %**, con unos 4 ms más por imagen (39 ms en total, 4 procesadores) y 191 MB de memoria pico. Con 10 vectores por persona (alta + 5 lecturas) reconoce más y responde más veces con un solo cuadro que con 5.

---

## 5. Instalación y Operación

- [`instalacion/windows/instalar-facial.ps1`](../../instalacion/windows/instalar-facial.ps1): copia `summit-facial` a `C:\SUMMIT\facial`, arma su entorno de Python con versiones fijas, baja y verifica los modelos, genera `FACIAL_TOKEN` y `FACIAL_CLAVE`, escribe `config.local.json` con permisos solo para administradores y recepción, y registra la tarea **"SUMMIT - Camara"** que abre el programa al iniciar sesión en recepción (y lo reabre si se cierra). Le da al servicio del backend permiso para correr esa tarea.
- La `FACIAL_CLAVE` va dentro de la copia de seguridad cifrada (sin ella los vectores no se pueden leer) y `restaurar-copia.ps1` la repone. `doctor.ps1` y `actualizar.ps1` revisan y actualizan el ingreso facial.
- Pruebas: 99 del programa de la cámara (`summit-facial/tests`, incluido `test_registro.py`) y, en el backend, `IngresoFacialTest`, `IngresoFacialProfesoresTest`, `RenovacionAltaTest`, `AnularIngresoTest`, `PedidosCamaraTest`, `AvisosYBotonCamaraTest`, `ConsultaAbiertaTest`, `ArranqueCamaraTest`, `LimiteDePedidosFacialTest` y `DispositivoDesdeEstaPcTest`.

### Marco legal (Ley 25.326)

Solo se guardan vectores (no fotos), cifrados y atados a la persona; solo de quien firmó el consentimiento por escrito, que queda registrado con quién lo cargó; se borran al retirarlo o con la baja; y el **DNI sigue siendo siempre la alternativa** (nadie está obligado a entrar por la cara). Quedan a cargo del gimnasio el texto del consentimiento para firmar, el criterio con menores, el cartel de la cámara y la inscripción de la base en la AAIP.
