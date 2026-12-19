<#
.SYNOPSIS
    Instala (o actualiza) el ingreso por reconocimiento facial: el servicio de la cámara (summit-facial) arranca solo
    cuando el usuario de recepción inicia sesión en Windows.

.DESCRIPTION
    1. Copia summit-facial del código (C:\SUMMIT\codigo\summit-facial) a C:\SUMMIT\facial, con su entorno de Python, sus
       dependencias (versiones fijas) y los modelos de OpenCV Zoo (verificados con su sha256).
    2. Genera las claves del ingreso facial en app\config\application.properties si faltan: FACIAL_TOKEN (con el que el
       servicio se identifica ante el backend) y FACIAL_CLAVE (cifra los vectores en la base). Una FACIAL_CLAVE que ya
       existe no se toca. Si las generó, reinicia el backend para que las tome.
    3. Deja en C:\SUMMIT\facial\config.local.json el token y la dirección del backend (solo lo leen los administradores
       y el usuario de recepción).
    4. Crea la tarea \SUMMIT\"SUMMIT - Camara": al iniciar sesión el usuario de recepción, corre el servicio sin ventana
       (pythonw) y deja lo que pasa en C:\SUMMIT\facial\logs\camara.log. Si se cierra, Windows lo vuelve a abrir.
    5. Deja que el botón de la cámara del panel abra el programa si no está corriendo: anota la tarea en la
       configuración del backend (FACIAL_TAREA_SERVICIO) y le da a la cuenta del backend permiso para correr esa tarea
       (solo leerla y correrla). El backend no abre el programa él mismo porque, como servicio, no tiene la webcam: le
       pide a Windows la tarea, que lo abre en la sesión de recepción. También con -Actualizar.

    Por qué al iniciar sesión y no como servicio de Windows: la cámara web se usa desde la sesión de un usuario. Un
    servicio corre en otra sesión, sin escritorio, y Windows no le asegura el acceso a la cámara. Como con Ollama, la PC
    de recepción tiene que iniciar sesión con ese usuario (sola, si se quiere que todo arranque sin tocar nada).

    Antes de correrlo hace falta Python 3.12 para todos los usuarios:
        winget install --id Python.Python.3.12 -e --scope machine

.PARAMETER Usuario
    Usuario de Windows que inicia sesión en la PC de recepción (el que tiene la cámara). Por defecto, el que tiene la
    sesión abierta ahora.

.PARAMETER Codigo
    Carpeta del código de SUMMIT (por defecto C:\SUMMIT\codigo). Se usa su subcarpeta summit-facial.

.PARAMETER Actualizar
    Solo actualiza el programa (código, dependencias y modelos) y reinicia la tarea. Lo usa actualizar.ps1.

.PARAMETER Quitar
    Quita la tarea (el servicio deja de arrancar). No borra las claves ni los vectores: para apagar el ingreso facial
    del todo, borrá FACIAL_TOKEN y FACIAL_CLAVE de app\config\application.properties y reiniciá el backend.

.EXAMPLE
    instalar-facial.ps1 -Usuario Recepcion
#>
[CmdletBinding()]
param(
    [string]$Usuario,
    [string]$Codigo,
    [switch]$Actualizar,
    [switch]$Quitar,
    [string]$Config
)

. (Join-Path $PSScriptRoot 'comun.ps1')

# Lo que se copia de summit-facial: el programa y las licencias de los modelos. No el entorno, los datos de prueba,
# los resultados ni la configuración local de la PC de desarrollo
$script:ArchivosFacial = @('servicio.py', 'enrolar.py', 'prototipo.py', 'calibracion.py', 'benchmark.py',
    'descargar_modelos.py', 'instalar_openvino.py', 'requirements.txt', 'README.md')

function Get-SummitPythonSistema {
    # El lanzador "py" que instala Python para todos los usuarios; si no, python.exe del PATH
    foreach ($candidato in @(@('py', @('-3.12', '-c', 'import sys; print(sys.executable)')), @('python', @('-c', 'import sys; print(sys.version_info >= (3, 12)); print(sys.executable)')))) {
        try {
            $r = Invoke-SummitPrograma -Programa $candidato[0] -Argumentos $candidato[1] -TiempoMaximoSegundos 30
            if ($r.Codigo -ne 0) { continue }
            $lineas = @(Get-SummitLineas $r.Salida)
            if ($candidato[0] -eq 'python' -and $lineas[0] -ne 'True') { continue }
            $ruta = $lineas[-1].Trim()
            if ($ruta -and (Test-Path -LiteralPath $ruta)) { return $ruta }
        } catch { }
    }
    return $null
}

function Copy-SummitFacial {
    param([string]$Origen, [string]$Destino)
    foreach ($archivo in $script:ArchivosFacial) {
        $ruta = Join-Path $Origen $archivo
        if (Test-Path -LiteralPath $ruta) { Copy-Item -LiteralPath $ruta -Destination $Destino -Force }
    }
    $paquete = Join-Path $Destino 'facial'
    if (Test-Path -LiteralPath $paquete) { Remove-Item -LiteralPath $paquete -Recurse -Force }
    New-Item -ItemType Directory -Path $paquete -Force | Out-Null
    Get-ChildItem -LiteralPath (Join-Path $Origen 'facial') -Filter '*.py' | Copy-Item -Destination $paquete -Force
    $modelos = Join-Path $Destino 'modelos'
    if (-not (Test-Path -LiteralPath $modelos)) { New-Item -ItemType Directory -Path $modelos -Force | Out-Null }
    Get-ChildItem -LiteralPath (Join-Path $Origen 'modelos') -Filter 'LICENSE-*.txt' -ErrorAction SilentlyContinue | Copy-Item -Destination $modelos -Force
}

# El botón de la cámara del panel abre el programa si no está corriendo. El backend es un servicio de Windows: corre
# aparte de la sesión de recepción, sin escritorio, y desde ahí la webcam no anda. Entonces le pide a Windows la tarea de
# la cámara (schtasks /Run), que abre el programa en la sesión de recepción. Para eso hacen falta la tarea en la
# configuración del backend y permiso para que la cuenta del backend la corra (leerla y correrla, nada más).
# Devuelve $true si cambió la configuración del backend (hay que reiniciarlo para que la tome).
function Enable-SummitArranqueDesdePanel {
    param($Cfg, [string]$CarpetaTareas, [string]$TareaNombre)
    $cambio = $false
    $rutaApp = Get-SummitRutaConfigApp $Cfg
    # Con barras comunes: en application.properties la barra invertida es un carácter especial
    $valor = ($CarpetaTareas + $TareaNombre).Replace('\', '/')
    if ((Get-SummitPropiedad -Ruta $rutaApp -Nombre 'FACIAL_TAREA_SERVICIO') -ne $valor) {
        Set-SummitPropiedad -Ruta $rutaApp -Nombre 'FACIAL_TAREA_SERVICIO' -Valor $valor
        $cambio = $true
    }
    $servicio = Get-CimInstance -ClassName Win32_Service -Filter "Name='$($Cfg.ServicioBackend)'" -ErrorAction SilentlyContinue
    if (-not $servicio) {
        Write-SummitRegistro "No encontré el servicio $($Cfg.ServicioBackend): cuando esté instalado, corré de nuevo este script para que el botón de la cámara pueda abrir el programa." 'AVISO'
        return $cambio
    }
    $cuenta = [string]$servicio.StartName
    if ($cuenta -in @('LocalSystem', '.\LocalSystem', 'NT AUTHORITY\SYSTEM')) {
        Write-SummitRegistro 'El backend corre como SYSTEM: ya puede pedir la tarea de la cámara.'
        return $cambio
    }
    $sid = (New-Object Security.Principal.NTAccount($cuenta)).Translate([Security.Principal.SecurityIdentifier]).Value
    $planificador = New-Object -ComObject 'Schedule.Service'
    $planificador.Connect()
    $tarea = $planificador.GetFolder($CarpetaTareas.TrimEnd('\')).GetTask($TareaNombre)
    $permisos = $tarea.GetSecurityDescriptor(4)  # 4: solo la lista de permisos (DACL)
    if ($permisos -notlike "*;;;$sid)*") {
        # GR + GX: leer y correr la tarea. No la puede cambiar ni borrar
        $tarea.SetSecurityDescriptor($permisos + "(A;;GRGX;;;$sid)", 0)
    }
    Write-SummitRegistro "La cuenta del backend ($cuenta) puede correr la tarea de la cámara: el botón del panel abre el programa si no está corriendo." 'OK'
    return $cambio
}

function Invoke-SummitPaso {
    param([string]$Programa, [string[]]$Argumentos, [string]$Directorio, [string]$Que, [int]$Segundos = 900)
    $r = Invoke-SummitPrograma -Programa $Programa -Argumentos $Argumentos -Directorio $Directorio -TiempoMaximoSegundos $Segundos
    if ($r.Codigo -ne 0) { throw "No se pudo $Que (código $($r.Codigo)): $(($r.Salida + ' ' + $r.Errores).Trim())" }
    return $r
}

$codigoSalida = 1
try {
    $cfg = Read-SummitConfig -Ruta $Config
    Assert-SummitAdministrador -Para 'instalar el ingreso facial'
    Start-SummitRegistro -Carpeta $cfg.CarpetaRegistros -Nombre 'facial.log'
    $carpetaTareas = '\SUMMIT\'
    $tareaNombre = $cfg.TareaCamara
    $destino = [string]$cfg.CarpetaFacial

    if ($Quitar) {
        if (Get-ScheduledTask -TaskPath $carpetaTareas -TaskName $tareaNombre -ErrorAction SilentlyContinue) {
            Stop-ScheduledTask -TaskPath $carpetaTareas -TaskName $tareaNombre -ErrorAction SilentlyContinue
            Unregister-ScheduledTask -TaskPath $carpetaTareas -TaskName $tareaNombre -Confirm:$false
            Write-SummitRegistro "Tarea $carpetaTareas$tareaNombre quitada: el servicio de la cámara ya no arranca solo." 'OK'
        } else {
            Write-SummitRegistro "No hay ninguna tarea $carpetaTareas$tareaNombre para quitar."
        }
        Write-SummitRegistro 'Las claves y los vectores siguen en SUMMIT: para apagar el ingreso facial del todo, borrá FACIAL_TOKEN y FACIAL_CLAVE de app\config\application.properties y reiniciá el backend.'
        $codigoSalida = 0
        exit 0
    }

    Write-SummitRegistro "=== Ingreso facial: $(if ($Actualizar) { 'actualización' } else { 'instalación' })"
    if (-not $Codigo) { $Codigo = Join-Path $cfg.Raiz 'codigo' }
    $origen = Join-Path $Codigo 'summit-facial'
    if (-not (Test-Path -LiteralPath (Join-Path $origen 'servicio.py'))) { throw "No encontré summit-facial en $origen (traé el código con git, INSTALACION.md paso 2)." }

    # --- 1. Programa, entorno de Python, dependencias y modelos
    $python = Get-SummitPythonSistema
    if (-not $python) { throw 'No encontré Python 3.12. Instalalo para todos los usuarios con:  winget install --id Python.Python.3.12 -e --scope machine  (y abrí otra ventana de PowerShell).' }
    Write-SummitRegistro "Python: $python"
    if (-not (Test-Path -LiteralPath $destino)) { New-Item -ItemType Directory -Path $destino -Force | Out-Null }
    $tarea = Get-ScheduledTask -TaskPath $carpetaTareas -TaskName $tareaNombre -ErrorAction SilentlyContinue
    if ($tarea -and $tarea.State -eq 'Running') {
        Write-SummitRegistro 'Deteniendo el servicio de la cámara para actualizarlo...'
        Stop-ScheduledTask -TaskPath $carpetaTareas -TaskName $tareaNombre
        Start-Sleep -Seconds 2
    }
    Copy-SummitFacial -Origen $origen -Destino $destino
    Write-SummitRegistro "Programa copiado en $destino." 'OK'
    $venv = Join-Path $destino '.venv'
    $pythonVenv = Join-Path $venv 'Scripts\python.exe'
    if (-not (Test-Path -LiteralPath $pythonVenv)) {
        Write-SummitRegistro 'Creando el entorno de Python...'
        [void](Invoke-SummitPaso -Programa $python -Argumentos @('-m', 'venv', $venv) -Que 'crear el entorno de Python')
    }
    Write-SummitRegistro 'Instalando las dependencias (versiones fijas de requirements.txt)...'
    [void](Invoke-SummitPaso -Programa $pythonVenv -Argumentos @('-m', 'pip', 'install', '--disable-pip-version-check', '-q', '-r', (Join-Path $destino 'requirements.txt')) -Directorio $destino -Que 'instalar las dependencias')
    Write-SummitRegistro 'Instalando OpenVINO (el motor del modelo de Intel), recortado a lo que usa...'
    [void](Invoke-SummitPaso -Programa $pythonVenv -Argumentos @('instalar_openvino.py') -Directorio $destino -Que 'instalar OpenVINO')
    Write-SummitRegistro 'Descargando y verificando los modelos (OpenCV Zoo e Intel)...'
    [void](Invoke-SummitPaso -Programa $pythonVenv -Argumentos @('descargar_modelos.py') -Directorio $destino -Que 'descargar los modelos')
    Write-SummitRegistro 'Dependencias y modelos listos.' 'OK'

    if (-not $Actualizar) {
        # --- 2. Claves del ingreso facial en el backend
        $rutaApp = Get-SummitRutaConfigApp $cfg
        $claves = Initialize-SummitClavesFaciales -RutaApp $rutaApp
        if ($claves.Nuevas) { Write-SummitRegistro "Claves del ingreso facial generadas en $rutaApp." 'OK' } else { Write-SummitRegistro 'Las claves del ingreso facial ya estaban: no se tocaron.' }

        # --- 3. Usuario de recepción, permisos y configuración del servicio
        if (-not $Usuario) {
            $Usuario = (Get-CimInstance -ClassName Win32_ComputerSystem).UserName
            if (-not $Usuario) { $Usuario = [Security.Principal.WindowsIdentity]::GetCurrent().Name }
        }
        if ($Usuario -notmatch '\\') { $Usuario = "$env:COMPUTERNAME\$Usuario" }
        try { [void](New-Object Security.Principal.NTAccount($Usuario)).Translate([Security.Principal.SecurityIdentifier]) } catch { throw "No existe el usuario de Windows $Usuario." }
        Write-SummitRegistro "Usuario de recepción: $Usuario"

        foreach ($carpeta in @('datos', 'logs')) {
            $ruta = Join-Path $destino $carpeta
            if (-not (Test-Path -LiteralPath $ruta)) { New-Item -ItemType Directory -Path $ruta -Force | Out-Null }
            # Ahí escribe el servicio (registro de puntajes y log): el usuario de recepción puede modificar
            Set-SummitAcl -Ruta $ruta -Reglas (Get-SummitReglasPrivadas -Extra @($Usuario))
        }
        $rutaJson = Join-Path $destino 'config.local.json'
        $json = [ordered]@{ summit_url = ([string]$cfg.UrlBackend).TrimEnd('/'); summit_token = $claves.Token } | ConvertTo-Json
        [IO.File]::WriteAllText($rutaJson, '', $script:SummitUtf8SinBom)
        Set-SummitAcl -Ruta $rutaJson -Reglas @(@($script:SidSistema, 'FullControl'), @($script:SidAdministradores, 'FullControl'), @($Usuario, 'Read'))
        [IO.File]::WriteAllText($rutaJson, $json, $script:SummitUtf8SinBom)
        Write-SummitRegistro "Token del servicio guardado en $rutaJson (solo administradores y $Usuario)." 'OK'

        # --- 4. Tarea: el servicio arranca al iniciar sesión el usuario de recepción, sin ventana
        $pythonw = Join-Path $venv 'Scripts\pythonw.exe'
        $registro = Join-Path $destino 'logs\camara.log'
        $accion = New-ScheduledTaskAction -Execute $pythonw -Argument ('servicio.py --registro "{0}"' -f $registro) -WorkingDirectory $destino
        $disparador = New-ScheduledTaskTrigger -AtLogOn -User $Usuario
        # Sin límite de tiempo; si se cierra por un error, Windows lo vuelve a abrir cada minuto; nunca dos a la vez
        $ajustes = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable `
            -ExecutionTimeLimit ([TimeSpan]::Zero) -RestartCount 999 -RestartInterval (New-TimeSpan -Minutes 1) -MultipleInstances IgnoreNew
        $principal = New-ScheduledTaskPrincipal -UserId $Usuario -LogonType Interactive -RunLevel Limited
        $definicion = New-ScheduledTask -Action $accion -Trigger $disparador -Settings $ajustes -Principal $principal `
            -Description "Servicio de la cámara del ingreso facial de SUMMIT (summit-facial). Registro: $registro."
        Register-ScheduledTask -TaskPath $carpetaTareas -TaskName $tareaNombre -InputObject $definicion -Force | Out-Null
        Write-SummitRegistro "Tarea $carpetaTareas$tareaNombre creada: arranca al iniciar sesión $Usuario." 'OK'

        # --- 5. El botón de la cámara del panel puede abrir el programa (la tarea se acaba de crear: sin permisos extra)
        $tareaEnConfig = Enable-SummitArranqueDesdePanel -Cfg $cfg -CarpetaTareas $carpetaTareas -TareaNombre $tareaNombre

        if ($claves.Nuevas -or $tareaEnConfig) {
            $servicio = Get-Service -Name $cfg.ServicioBackend -ErrorAction SilentlyContinue
            if ($servicio) {
                Write-SummitRegistro "Reiniciando $($cfg.ServicioBackend) para que tome la configuración del ingreso facial..."
                Restart-Service -Name $cfg.ServicioBackend -Force
            } else {
                Write-SummitRegistro "No encontré el servicio $($cfg.ServicioBackend): reinicialo cuando esté instalado para que tome las claves." 'AVISO'
            }
        }
    } elseif (Get-ScheduledTask -TaskPath $carpetaTareas -TaskName $tareaNombre -ErrorAction SilentlyContinue) {
        # Actualización de una instalación anterior al botón de la cámara: se le da lo que necesita (paso 5)
        if (Enable-SummitArranqueDesdePanel -Cfg $cfg -CarpetaTareas $carpetaTareas -TareaNombre $tareaNombre) {
            if (Get-Service -Name $cfg.ServicioBackend -ErrorAction SilentlyContinue) {
                Write-SummitRegistro "Reiniciando $($cfg.ServicioBackend) para que tome la configuración del ingreso facial..."
                Restart-Service -Name $cfg.ServicioBackend -Force
            }
        }
    }

    # --- Arrancar ahora si el usuario de recepción tiene la sesión abierta
    $tarea = Get-ScheduledTask -TaskPath $carpetaTareas -TaskName $tareaNombre -ErrorAction SilentlyContinue
    $sesion = (Get-CimInstance -ClassName Win32_ComputerSystem).UserName
    if ($tarea -and $sesion -and $tarea.Principal.UserId -and ($sesion -like "*$($tarea.Principal.UserId.Split('\')[-1])")) {
        Start-ScheduledTask -TaskPath $carpetaTareas -TaskName $tareaNombre
        Write-SummitRegistro 'Servicio de la cámara arrancado: en Control de acceso el botón de la cámara tiene que ponerse verde ("Cámara prendida") en unos segundos.' 'OK'
    } elseif ($tarea) {
        Write-SummitRegistro "El servicio arranca cuando $($tarea.Principal.UserId) inicie sesión." 'AVISO'
    }
    Write-SummitRegistro "Listo. Lo que hace el servicio queda en $(Join-Path $destino 'logs\camara.log'). El alta facial se hace desde la ficha del socio." 'OK'
    $codigoSalida = 0
} catch {
    Write-SummitRegistro "ERROR: $($_.Exception.Message)" 'ERROR'
    $codigoSalida = 1
}
exit $codigoSalida
