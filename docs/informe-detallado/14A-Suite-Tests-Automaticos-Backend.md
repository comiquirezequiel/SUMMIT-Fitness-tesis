# 14A - Suite de Tests Automáticos (Backend)

Este documento detalla la **suite de tests automáticos** del backend de **SUMMIT**: 263 pruebas en 37 clases (al 27/11/2026, todas en verde en la corrida del 11/12/2026; la sección 2.4 lista las que se agregaron después de la primera versión) que verifican de punta a punta las reglas críticas del gimnasio (permisos, control de acceso, cobros (también por la API y con pedidos simultáneos), cobro con tarjeta, caja, congelamientos, certificados, seguimiento, importación, factura electrónica y las reglas del asistente de IA) contra un **MySQL real**, sin tocar la base de desarrollo ni llamar a servicios externos.

---

## 1. Explicación de Relaciones del Área (Arquitectura Punta a Punta)

### Flujo Integral de la Suite

1. **Ejecución**: `./mvnw.cmd test` (o `mvnw test`) dentro de `summit-backend`. Las clases de integración activan el perfil `test` y cargan [`application-test.properties`](../../summit-backend/src/test/resources/application-test.properties).

2. **Aislamiento de la base**: los tests usan una base aparte, **`summit_test`**, en el mismo MySQL que la de desarrollo (con el usuario y la contraseña de `application-local.properties`). Se crea sola (`createDatabaseIfNotExist=true`) y se vacía al empezar cada corrida: la arman de cero las **migraciones de Flyway** y Hibernate solo controla que coincidan con las entidades (`ddl-auto=validate`), así un error en una migración aparece en los tests. Antes, Hibernate armaba todas las tablas al empezar y las borraba al terminar (`ddl-auto=create-drop`). Se usa MySQL y no una base en memoria para no ocultar diferencias de dialecto.

3. **Aislamiento entre tests**: la clase base [`PruebaIntegracion`](../../summit-backend/src/test/java/com/summit/backend/PruebaIntegracion.java) es `@Transactional`: **cada test corre en una transacción que se deshace al terminar**, así nada de lo que crea un test (socios, planes, cobros, cambios en las reglas) lo ve el siguiente.

4. **Sin salir de la PC**: sin IA (`summit.ia.habilitada=false`), sin sincronización de Mercado Pago, el cobro con tarjeta contra el **simulador de Mercado Pago** y la factura electrónica contra el **simulador de ARCA**. Las tareas programadas que dependen del tiempo (débitos, tarjetas en proceso, reintentos de ARCA) se postergan 24 horas: cada test las llama cuando las necesita. Los archivos van a `target/uploads-test`.

5. **Pruebas unitarias puras**: [`AsistenteIaReglasTest`](../../summit-backend/src/test/java/com/summit/backend/service/AsistenteIaReglasTest.java) no levanta Spring: prueba directamente las reglas estáticas de `AsistenteIaService` (`advertencias`, `fechaEnIso`, `dniValido` y `noEsPatologia`).

### Diagrama de Arquitectura de la Suite

```mermaid
flowchart TD
    Props["application-test.properties\nMySQL summit_test, create-drop\nsin IA, MP y ARCA simulados"]
    Base["PruebaIntegracion\n@SpringBootTest @AutoConfigureMockMvc\n@ActiveProfiles(test) @Transactional\nayudas: usuario, socio, plan, membresia,\napto, socioAlDia, ingreso, reglasDeAcceso, token, cobro"]

    Props --> Base

    subgraph Integracion ["Integración (extienden PruebaIntegracion)"]
        Perm["PermisosTest (8)\nMockMvc + JWT"]
        Acc["ControlAccesoTest (15)"]
        Cob["CobrosTest (21)"]
        CobH["CobrosHttpTest (3)\nMockMvc + Idempotency-Key"]
        CobC["CobrosConcurrentesTest (2)\nvarios hilos, sin transacción"]
        Tar["CobroConTarjetaTest (10)"]
        Caja["CajaTest (7)"]
        Cong["CongelamientoTest (7)"]
        Cert["CertificadosTest (9)"]
        Seg["SeguimientoTest (4)"]
        Imp["ImportacionSociosTest (1)"]
        Fac["FacturacionTest (16)"]
    end

    Unit["AsistenteIaReglasTest (11)\nunitario, sin Spring"]

    Base --> Perm
    Base --> Acc
    Base --> Cob
    Base --> CobH
    Base --> CobC
    Base --> Tar
    Base --> Caja
    Base --> Cong
    Base --> Cert
    Base --> Seg
    Base --> Imp
    Base --> Fac

    Perm -.-> SC["SecurityConfig, JwtAuthenticationFilter (02A)"]
    Acc -.-> AS["AsistenciaService (07A)"]
    Cob -.-> PS["PagoService (05A)"]
    CobH -.-> PS
    CobC -.-> PS
    Tar -.-> MP["CobroConTarjetaService + simulador MP (05A)"]
    Caja -.-> CS["CajaService (05A)"]
    Cong -.-> CgS["CongelamientoService (04)"]
    Cert -.-> CmS["CertificadoMedicoService (08)"]
    Seg -.-> SS["SeguimientoService (11)"]
    Imp -.-> IS["ImportacionSociosService (03A)"]
    Fac -.-> FS["FacturacionService + SimuladorArca (13A)"]
    Unit -.-> IA["AsistenteIaService.advertencias (08)"]
```

---

## 2. Análisis Detallado Archivo por Archivo

---

### 2.1. [`application-test.properties`](../../summit-backend/src/test/resources/application-test.properties)

| Propiedad | Valor | Propósito |
| :--- | :--- | :--- |
| `spring.datasource.url` | `jdbc:mysql://localhost:3306/summit_test?createDatabaseIfNotExist=true...` | Base aparte que se crea sola. |
| `spring.jpa.hibernate.ddl-auto`, `spring.flyway.clean-disabled` | `validate`, `false` | La base se vacía y se arma con las migraciones; Hibernate solo verifica que coincidan con las entidades. |
| `jwt.secret` | clave de prueba | Solo sirve para los tests. |
| `summit.uploads.dir` | `target/uploads-test` | Archivos (certificados, fotos, logo) fuera del proyecto real. |
| `summit.ia.habilitada` | `false` | Sin Ollama. |
| `summit.pagos.mp.sincronizar-ms` | 86400000 | Sin sincronizar débitos con Mercado Pago. |
| `summit.pagos.mp.access-token`, `summit.pagos.mp.public-key`, `spring.mail.host` | vacías | Nada sale de la PC aunque `application-local.properties` tenga las credenciales reales: con la de Mercado Pago, la baja de un socio con débito llamaría a la API de verdad. |
| `summit.pagos.tarjeta.modo`, `summit.pagos.tarjeta.revisar-ms` | `SIMULADOR`, 86400000 | Tarjeta contra el simulador; la revisión de los pagos en proceso la llama cada test. |
| `summit.arca.habilitada`, `summit.arca.ambiente`, `summit.arca.reintentos-ms` | `true`, `SIMULADOR`, 86400000 | Factura contra el simulador de ARCA; cada test procesa la cola cuando quiere. |
| `summit.facial.token`, `summit.facial.clave` | claves fijas de prueba | El ingreso facial prendido en los tests. |
| `summit.facial.tarea-servicio`, `summit.facial.carpeta-servicio` | vacías | Los tests nunca abren el programa de la cámara, aunque la configuración local diga cómo. |
| `logging.level.*` | `WARN` / `ERROR` | Salida limpia. |

### 2.2. [`PruebaIntegracion.java`](../../summit-backend/src/test/java/com/summit/backend/PruebaIntegracion.java)

- **Anotaciones**: `@SpringBootTest`, `@AutoConfigureMockMvc`, `@ActiveProfiles("test")`, `@Transactional`.
- **Inyecta**: `MockMvc`, los repositorios de usuarios, planes, suscripciones, asistencias, certificados y configuración, `ConfiguracionAccesoService`, `JwtTokenProvider` y `PasswordEncoder`.

| Ayuda | Lógica |
| :--- | :--- |
| `usuario(Rol)` | Usuario activo con contraseña `Prueba123` ya elegida, y DNI, email y teléfono únicos (contador `AtomicInteger NUMERO`). |
| `socio()` | Un usuario `SOCIO`. |
| `plan(precio, vecesPorSemana)` | Plan de 30 días (`null` = pase libre). |
| `membresia(socio, plan, vence)` | Suscripción activa de 30 días hasta esa fecha. |
| `apto(socio, vence, estado)` | Certificado médico con ese vencimiento y estado. |
| `socioAlDia()` | Cuota (20 días) y apto (200 días) al día, pase libre. |
| `ingreso(socio, cuando)` | Un ingreso permitido por molinete. |
| `reglasDeAcceso(cambio)` | Cambia la configuración de acceso solo para ese test. |
| `token(usuario)` | `"Bearer " + JWT` para llamar a la API. |
| `cobro(socio, plan, totalMostrado)` | Pedido de cobro en efectivo con el total que vio recepción. |

---

### 2.3. Clases de test

#### [`PermisosTest`](../../summit-backend/src/test/java/com/summit/backend/PermisosTest.java) (8) — permisos por rol y por estado de la cuenta, llamando a la API con `MockMvc`
| Test | Verifica |
| :--- | :--- |
| `sinSesionLaApiResponde401` | Sin token, `401`. |
| `elProfesorVeLosSociosPeroNoCobraNiVeLaCaja` | Ve socios; no cobra, ni ve la caja ni el seguimiento (`403`). |
| `elProfesorRecibeLaFichaDelSocioSinContactoNiCobros` | En la ficha y en la lista, el profesor recibe el socio con nombre y DNI pero sin email ni teléfono (`SocioResponseDTO.paraEntrenamiento()`); recepción sí ve el teléfono. |
| `recepcionCobraYVeLaCajaPeroNoCambiaReglasNiImporta` | Ve la caja y las reglas; no las cambia, no borra descuentos, no importa socios ni verifica pagos. |
| `elAdminCambiaLasReglasDeMembresia` | `PUT /api/configuracion/membresias` responde `200`. |
| `unSocioNoEntraAlSistema` | El login de un `SOCIO` responde "Credenciales inválidas": el sistema es solo para el personal. |
| `conUnaContrasenaTemporalPrimeroTieneQueCambiarla` | `403` con `codigo: CAMBIAR_PASSWORD`. |
| `unaCuentaDadaDeBajaPierdeLaSesion` | Un token de una cuenta dada de baja deja de valer al instante. |

#### [`ControlAccesoTest`](../../summit-backend/src/test/java/com/summit/backend/service/ControlAccesoTest.java) (15) — reglas de ingreso de `AsistenciaService`
Con la configuración por defecto (se exigen cuota y apto, 3 días de gracia para la cuota y 7 para el apto, sin excepciones): entra con todo al día; no entra sin membresía; con la cuota vencida **dentro** de la gracia entra con aviso y **fuera** no; con el apto vencido no entra ni con excepción; con el apto rechazado no entra; sin días del plan en la semana no entra; volver el mismo día no descuenta otro día; con excepciones habilitadas recepción lo deja pasar con la cuota vencida y sin habilitarlas no; el intento denegado **pasa a ser** el ingreso por excepción (queda un solo registro, no denegado y permitido); si recepción cobra y vuelve a verificar también queda un solo registro; el intento de otro socio no se toca; una cuenta dada de baja no entra; con la membresía congelada no entra hasta que termina; el personal no pasa por los controles de socio.

#### [`CobrosTest`](../../summit-backend/src/test/java/com/summit/backend/service/CobrosTest.java) (21) — `PagoService`
Solo un cobro **aprobado** extiende la membresía, y desde el vencimiento actual; uno a verificar no la extiende hasta que el admin lo aprueba; uno rechazado no la extiende; el efectivo no puede quedar a verificar; el total es **plan − descuento + matrícula** (sin matrícula si ya tiene membresía); la matrícula se puede bonificar; si el total cambió (o falta el que vio recepción) no se cobra nada; la matrícula vuelve a cobrarse después de mucho tiempo sin cuota; la lista de socios marca el cobro a verificar hasta que se confirma; un cobro a verificar olvidado no frena el siguiente; **el mismo intento repetido devuelve el cobro ya registrado** y otro intento es otro cobro; un cobro viejo o rechazado no pide confirmación; la clave de un intento no sirve para otro socio; un débito automático no se carga a mano. **Matrícula aparte** (alta con débito automático): se cobra sin extender la membresía y después no vuelve a corresponder; no se cobra dos veces; si cambió su monto o el pedido es "a verificar" no se cobra; sin matrícula que cobrar no registra nada; anularla no toca la membresía.

#### [`CobrosHttpTest`](../../summit-backend/src/test/java/com/summit/backend/CobrosHttpTest.java) (3) — el cobro de recepción por la API, como lo llama el panel
Sin la clave del intento (encabezado `Idempotency-Key`) no se cobra (`400`); el mismo pedido repetido devuelve el mismo cobro; otro puesto que cobra enseguida al mismo socio tiene que confirmar (`409` con el código `COBRO_REPETIDO`).

#### [`CobrosConcurrentesTest`](../../summit-backend/src/test/java/com/summit/backend/service/CobrosConcurrentesTest.java) (2) — cobros que llegan al mismo tiempo desde varios hilos
No corren dentro de una transacción (cada hilo necesita ver lo que confirmó el otro) y borran lo que crean: el mismo pedido al mismo tiempo registra un solo cobro; varios puestos al mismo tiempo registran un solo cobro y los demás tienen que confirmar.

#### [`CobroConTarjetaTest`](../../summit-backend/src/test/java/com/summit/backend/service/CobroConTarjetaTest.java) (10) — `CobroConTarjetaService` contra el simulador de Mercado Pago
El **titular de la tarjeta de prueba** decide el resultado, como en Mercado Pago (`APRO` aprueba, `CONT` queda en proceso, `FUND` rechaza): una aprobada registra el cobro y extiende la membresía; una rechazada no registra nada; un pago en proceso queda a verificar y se confirma solo cuando se acredita; **el mismo intento repetido no cobra dos veces** (clave de idempotencia), tampoco cuando lleva matrícula (no se confunde con un cambio de precio); un cobro que quedó sin registrar se registra solo, y su reintento lo registra sin cobrar de nuevo; una tarjeta rechazada cierra el intento; con un cobro de hace instantes no se llega a cobrar la tarjeta; si cambió el total no se llega a cobrar.

#### [`CajaTest`](../../summit-backend/src/test/java/com/summit/backend/service/CajaTest.java) (7) — `CajaService`
El efectivo esperado es **fondo + cobros en efectivo − gastos en efectivo**; un gasto en efectivo no puede superar lo que hay en la caja (por transferencia no importa); un gasto que pagó el dueño no sale de la caja pero suma en los gastos del día; un gasto anulado no cuenta; con diferencia el cierre pide una observación; al cerrar queda el fondo para el turno siguiente; no se retira más efectivo del que hay.

#### [`CongelamientoTest`](../../summit-backend/src/test/java/com/summit/backend/service/CongelamientoTest.java) (7) — `CongelamientoService`
Con las reglas por defecto (7 días o más y hasta 30 por año): congelar corre el vencimiento esos días; no se congela para atrás ni menos del mínimo; dos congelamientos no se superponen; no se pasa del máximo por año (cuenta por el año en que empieza cada uno); si la membresía vence antes de empezar no se congela; anular uno programado devuelve todos los días; si vuelve antes se descuentan solo los días que usó.

#### [`CertificadosTest`](../../summit-backend/src/test/java/com/summit/backend/service/CertificadosTest.java) (9) — `CertificadoMedicoService`
Vale **365 días** desde la emisión (Ley 5397); no se carga con fecha futura ni ya vencido; uno rechazado deja de habilitar el ingreso. **Pendiente de revisión**: uno pendiente habilita el ingreso (con aviso en la ficha de recepción); el profesor lo aprueba o lo rechaza; recepción también lo decide; el profesor no puede dejar pendiente ni cargar certificados (`403`); por la API, el profesor ve los pendientes, corrige las patologías y aprueba; uno pendiente que llega a su vencimiento queda vencido.

#### [`SeguimientoTest`](../../summit-backend/src/test/java/com/summit/backend/service/SeguimientoTest.java) (4) — `SeguimientoService`
Un socio al día que hace 20 días que no viene es **alerta media**; quien vino esta semana no aparece; la tarea de inactividad no se duplica y se resuelve sola cuando vuelve; la cuota por vencer no genera tarea y la vencida se resuelve sola cuando renueva.

#### [`ImportacionSociosTest`](../../summit-backend/src/test/java/com/summit/backend/service/ImportacionSociosTest.java) (1) — `ImportacionSociosService`
`importaCadaFilaPorSeparado`: una planilla de 5 filas da `CREADO` (con la membresía hasta la fecha de la planilla), `EXISTE` (al que ya estaba no se le cambia nada), `ERROR` (email inválido), `CREADO` con aviso (el plan no existe) y `ERROR` (DNI repetido en la planilla).

#### [`FacturacionTest`](../../summit-backend/src/test/java/com/summit/backend/service/FacturacionTest.java) (16) — `FacturacionService` contra el simulador de ARCA
- `@BeforeEach simuladorDeCero()`: reinicia el simulador. Ayudas: `datosFiscales`, `cobrar`, `procesar` (procesa la cola y devuelve el comprobante).
- **Emisión**: un cobro sale con **Factura C** y el QR de ARCA (no se factura dos veces; el período es la membresía pagada); con responsable inscripto sale **Factura B** con el IVA contenido (el simulador valida el 21 %); un cobro a verificar se factura recién al aprobarse; un cobro sin monto no se factura; sin datos fiscales la factura espera y sale al completarlos.
- **Cortes y rechazos** (con `simulador.fallar(...)`): si se pierde la respuesta se le pregunta a ARCA y **no se duplica el número**; si el pedido no llegó vuelve a salir con el mismo número; con ARCA caído (o un error interno) espera **sin gastar número**; un rechazo no gasta el número y se puede reintentar.
- **Anulación**: se anula con una nota de crédito de la misma letra; un cobro con la factura anulada se vuelve a facturar con el DNI; con "identificar socio" sale con su DNI si es válido.
- **Varios**: si ARCA desconoce el permiso de acceso se pide otro; el estado y la prueba de conexión con el simulador; la CUIT se valida con su dígito verificador (con guiones y espacios se acepta y se guarda sin ellos); recepción ve las facturas pero solo el admin carga los datos y anula (`MockMvc`).

#### [`AsistenteIaReglasTest`](../../summit-backend/src/test/java/com/summit/backend/service/AsistenteIaReglasTest.java) (17) — reglas exactas con las que `AsistenteIaService` revisa lo que leyó la IA
Un certificado en regla no tiene advertencias; el DNI se compara solo por los números; avisa si es de otra persona; si no se leyó el DNI no acusa en falso; avisa si dice que no está apto; avisa si tiene más de un año; distingue una fecha futura de una que no existe; pide la matrícula del médico con número; acepta la fecha escrita como día/mes/año (`fechaEnIso`); descarta un DNI que no tiene 7 u 8 dígitos (`dniValido`); no toma como patología los signos vitales ni las negaciones (`noEsPatologia`).

---

### 2.4. Clases agregadas después (al 27/11/2026)

A las 13 clases de arriba (con más casos: `AsistenteIaReglasTest` tiene hoy 17) se sumaron 24. **Total: 270 tests en 37 clases**. `OcrParidadManualTest` se saltea siempre (es manual) y tres tests dependen de la fecha y se saltean solos algunos días (`assumeTrue`): uno de `CongelamientoTest` cerca de fin de año, uno de `ControlAccesoTest` los lunes y uno de `AnularIngresoTest` antes del jueves. En la corrida del 15/12/2026 (martes): 270 corridos, 0 fallas, 3 salteados. Además, el panel tiene 19 tests (`npm test`, entre ellos `modo-oscuro.test.js`, que falla si algún texto blanco queda sobre un fondo que el modo oscuro invierte, y el de `celdaCsv`, que no deja pasar fórmulas de Excel al CSV) y el programa de la cámara 99 (`summit-facial/tests`, entre ellos `test_registro.py`: el registro de un día por archivo que dura 30 días).

#### [`CatalogoContraindicacionesTest`](../../summit-backend/src/test/java/com/summit/backend/config/CatalogoContraindicacionesTest.java) (3)
Contraindicaciones del catálogo base que no se pueden perder (LUMBAR, HERNIA, CERVICAL, HOMBRO): son las que hacen que el constructor avise antes de indicar un ejercicio que carga una zona lesionada.

#### [`CatalogoVideosTest`](../../summit-backend/src/test/java/com/summit/backend/config/CatalogoVideosTest.java) (2)
Cada ejercicio visible del catálogo base trae su video del frontend (`/ejercicios/x.webm`) y su miniatura `x.jpg`, y los archivos existen.

#### [`DataSeederContraindicacionesTest`](../../summit-backend/src/test/java/com/summit/backend/config/DataSeederContraindicacionesTest.java) (5)
Cómo se sincronizan las contraindicaciones de los ejercicios base: manda el catálogo (también cuando quita una etiqueta), pero se respeta lo que el gimnasio agregó o sacó a mano.

#### [`LimiteDePedidosFacialTest`](../../summit-backend/src/test/java/com/summit/backend/config/LimiteDePedidosFacialTest.java) (2)
El programa de la cámara y los paneles están en la misma PC (misma IP): que los paneles lleguen a su límite no le hace perder un ingreso a la cámara.

#### [`AltaSocioSinEmailTest`](../../summit-backend/src/test/java/com/summit/backend/service/AltaSocioSinEmailTest.java) (5)
El alta de socios sin email (V9): varios socios sin email, email inválido o repetido, edición, alta por la API e importación sin email.

#### [`AnularIngresoTest`](../../summit-backend/src/test/java/com/summit/backend/service/AnularIngresoTest.java) (8)
Anular un ingreso mal reconocido: no cuenta como día, solo de hoy y una vez, por la API recepción sí y el profesor no, borra la lectura de la cara sin tocar el alta, y las reglas de días por semana con varios ingresos el mismo día.

#### [`ArchivoMediaEjercicioTest`](../../summit-backend/src/test/java/com/summit/backend/service/ArchivoMediaEjercicioTest.java) (2)
La demostración de un ejercicio puede ser GIF, imagen o video (WebM o MP4): se reconoce por el contenido, no por la extensión.

#### [`AuditoriaFase1Test`](../../summit-backend/src/test/java/com/summit/backend/service/AuditoriaFase1Test.java) (10)
Lo que corrigió la fase 1 de la auditoría: la membresía solo se extiende con un cobro, la baja de un socio corta su débito automático (sin la credencial de Mercado Pago se da de baja solo en el sistema y avisa), el cruce de patologías, entre otros. En una PC con la credencial real de Mercado Pago en `application-local.properties`, el test de la baja sin credencial falla: hay que vaciarla para correrlo.

#### [`AuditoriaFase2Test`](../../summit-backend/src/test/java/com/summit/backend/service/AuditoriaFase2Test.java) (13)
Lo que corrigió la fase 2: la caja mira cuándo se acreditó cada cobro, un cobro aprobado se puede anular (con su factura), el tope de descuento de recepción, el seguimiento de los débitos dados de baja y las alertas por reembolsos y contracargos. Desde el 27/11 también el bloqueo del login en dos niveles (`elBloqueoEsPorLugarSalvoQueLosFallosVenganDeMuchosLados`): 5 fallos desde una PC la bloquean solo a ella, y 20 desde distintos lugares bloquean la cuenta en todos lados.

#### [`MensajesDeErrorTest`](../../summit-backend/src/test/java/com/summit/backend/config/MensajesDeErrorTest.java) (3)
`GlobalExceptionHandler.mensajeParaElUsuario` (27/11): el mensaje que escribió SUMMIT llega tal cual; el de una librería (Java, Spring, Hibernate) se cambia por el genérico; sin mensaje, también va el genérico.

#### [`DispositivoDesdeEstaPcTest`](../../summit-backend/src/test/java/com/summit/backend/security/DispositivoDesdeEstaPcTest.java) (3)
`DispositivoFacialFilter.desdeEstaPc` (27/11): un pedido de la misma PC (127.0.0.1, ::1) pasa; uno de otra PC de la red (192.168.1.77, 10.0.0.5, fe80::1), no; sin IP, tampoco.

#### [`AuditoriaPendientesTest`](../../summit-backend/src/test/java/com/summit/backend/service/AuditoriaPendientesTest.java) (8)
Lo que había quedado sin test en las fases 2 y 3: reglas de las reservas, el rastro de un ejercicio contraindicado que se agrega igual, y otros.

#### [`AvisosYBotonCamaraTest`](../../summit-backend/src/test/java/com/summit/backend/service/AvisosYBotonCamaraTest.java) (9)
El aviso de cada ingreso en la barra del panel y el botón para prender, apagar y prestar la cámara.

#### [`IngresoFacialProfesoresTest`](../../summit-backend/src/test/java/com/summit/backend/service/IngresoFacialProfesoresTest.java) (10)
Los profesores por la cara: el alta la hace solo el administrador, cada paso es la entrada o la salida de su turno (como con el DNI), una lectura repetida no se registra, recepción deshace un paso mal reconocido dentro de los 15 minutos y al desactivarlo se borran sus datos faciales.

#### [`IngresoFacialTest`](../../summit-backend/src/test/java/com/summit/backend/service/IngresoFacialTest.java) (12)
Ingreso facial de socios: alta con consentimiento, vectores cifrados (y atados a la persona), las mismas reglas que con el DNI, lecturas recientes que rotan sin tocar el alta, borrado con la baja y permisos del programa de la cámara.

#### [`PedidosCamaraTest`](../../summit-backend/src/test/java/com/summit/backend/service/PedidosCamaraTest.java) (8)
El alta facial pedida desde el panel que hace la cámara (también con la cámara apagada) y el préstamo de la cámara para la foto del socio.

#### [`TamanoCertificadoTest`](../../summit-backend/src/test/java/com/summit/backend/service/TamanoCertificadoTest.java) (5)
Antes de abrir un certificado se mira el tamaño que declara la imagen: un archivo chico que declara una imagen enorme no deja al backend sin memoria.

#### [`ZonasDelCuerpoTest`](../../summit-backend/src/test/java/com/summit/backend/service/ZonasDelCuerpoTest.java) (9)
El diccionario de patologías → zonas del cuerpo de la regla firme (sin IA), con casos de los aptos de prueba.

#### [`ArranqueCamaraTest`](../../summit-backend/src/test/java/com/summit/backend/service/facial/ArranqueCamaraTest.java) (3)
Cómo abre el backend el programa de la cámara (la tarea de Windows y la carpeta de desarrollo).

#### [`ConsultaAbiertaTest`](../../summit-backend/src/test/java/com/summit/backend/service/facial/ConsultaAbiertaTest.java) (5)
La consulta abierta del panel (long polling): contesta en cuanto pasa algo y, si no pasa nada, al vencer la espera. Sin Spring.

#### [`RenovacionAltaTest`](../../summit-backend/src/test/java/com/summit/backend/service/facial/RenovacionAltaTest.java) (9)
La renovación lenta del alta facial: una captura por mes como mucho, nunca las 2 fijas, nada si hubo una anulación y solo con lecturas de varios días parecidas entre sí y al alta.

#### [`MotorOcrTest`](../../summit-backend/src/test/java/com/summit/backend/service/ocr/MotorOcrTest.java) (4)
El OCR (modelos ONNX) y la detección de casillas, con imágenes dibujadas en el test.

#### [`ParserCertificadoTest`](../../summit-backend/src/test/java/com/summit/backend/service/ocr/ParserCertificadoTest.java) (9)
Las reglas del camino rápido de la lectura de certificados (`ParserCertificado`), con renglones como los que devuelve el OCR en certificados de prueba.

#### [`OcrParidadManualTest`](../../summit-backend/src/test/java/com/summit/backend/service/ocr/OcrParidadManualTest.java) (1)
Herramienta de medición (salteada en la corrida normal): pasa un set de aptos de prueba por el OCR y el parser y guarda el resultado.

