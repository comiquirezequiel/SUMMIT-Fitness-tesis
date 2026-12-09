"""El archivo de registro del servicio (logs\\camara.log), un día por archivo.

camara.log es el de hoy. Cuando cambia el día se guarda como camara.log.AAAA-MM-DD y se borran los de hace más de
DIAS_DE_REGISTRO días: dice quién entró y cuándo (con el id del socio, no el nombre), y ese historial ya está en
SUMMIT. Antes se cortaba por tamaño (5 MB) y llegaba a guardar meses.
"""
import threading
from datetime import date, timedelta
from pathlib import Path

DIAS_DE_REGISTRO = 30


class RegistroDiario:
    """Se usa como sys.stdout y sys.stderr (sin consola, lo que se imprime iría a ningún lado). hoy: para los tests."""

    encoding = "utf-8"

    def __init__(self, ruta, dias: int = DIAS_DE_REGISTRO, hoy=date.today):
        self._ruta = Path(ruta)
        self._dias = dias
        self._hoy = hoy
        self._lock = threading.Lock()
        self._ruta.parent.mkdir(parents=True, exist_ok=True)
        # Si quedó el de otro día (la PC estuvo apagada), se archiva con la fecha en que se escribió por última vez
        self._dia = date.fromtimestamp(self._ruta.stat().st_mtime) if self._ruta.exists() else self._hoy()
        self._archivo = None
        if self._dia != self._hoy():
            self._rotar()
        self._archivo = open(self._ruta, "a", encoding="utf-8", buffering=1)

    def write(self, texto: str) -> int:
        with self._lock:
            if self._hoy() != self._dia:
                self._archivo.close()
                self._rotar()
                self._archivo = open(self._ruta, "a", encoding="utf-8", buffering=1)
            return self._archivo.write(texto)

    def flush(self):
        with self._lock:
            self._archivo.flush()

    def isatty(self) -> bool:
        return False

    def close(self):
        with self._lock:
            self._archivo.close()

    def _rotar(self):
        if self._ruta.exists():
            destino = self._ruta.with_name(f"{self._ruta.name}.{self._dia.isoformat()}")
            if destino.exists():
                # Ya había uno de ese día (se reinició justo al cambiar de día): se le agrega al final
                with open(destino, "a", encoding="utf-8") as anterior:
                    anterior.write(self._ruta.read_text(encoding="utf-8"))
                self._ruta.unlink()
            else:
                self._ruta.replace(destino)
        self._dia = self._hoy()
        self._limpiar()

    def _limpiar(self):
        limite = self._hoy() - timedelta(days=self._dias)
        for viejo in self._ruta.parent.glob(self._ruta.name + ".*"):
            try:
                dia = date.fromisoformat(viejo.name[len(self._ruta.name) + 1:])
            except ValueError:
                continue  # no es uno de estos (por ejemplo, el camara.log.1 del formato anterior: se borra a mano)
            if dia < limite:
                viejo.unlink(missing_ok=True)
