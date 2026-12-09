"""Datos del equipo para el benchmark: memoria del proceso, nombre de la CPU y límite de núcleos (solo Windows)."""
import ctypes
import os
import platform
import socket
import sys

_WINDOWS = sys.platform == "win32"

if _WINDOWS:
    from ctypes import wintypes

    class _ContadoresMemoria(ctypes.Structure):
        _fields_ = [("cb", wintypes.DWORD), ("PageFaultCount", wintypes.DWORD),
                    ("PeakWorkingSetSize", ctypes.c_size_t), ("WorkingSetSize", ctypes.c_size_t),
                    ("QuotaPeakPagedPoolUsage", ctypes.c_size_t), ("QuotaPagedPoolUsage", ctypes.c_size_t),
                    ("QuotaPeakNonPagedPoolUsage", ctypes.c_size_t), ("QuotaNonPagedPoolUsage", ctypes.c_size_t),
                    ("PagefileUsage", ctypes.c_size_t), ("PeakPagefileUsage", ctypes.c_size_t)]

    _kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
    _psapi = ctypes.WinDLL("psapi", use_last_error=True)
    _kernel32.GetCurrentProcess.restype = wintypes.HANDLE
    _kernel32.SetProcessAffinityMask.argtypes = [wintypes.HANDLE, ctypes.c_size_t]
    _psapi.GetProcessMemoryInfo.argtypes = [wintypes.HANDLE, ctypes.POINTER(_ContadoresMemoria), wintypes.DWORD]


def memoria_mb() -> tuple[float, float]:
    """(actual, pico) de la memoria física del proceso (working set), en MB."""
    if not _WINDOWS:
        return float("nan"), float("nan")
    c = _ContadoresMemoria()
    c.cb = ctypes.sizeof(c)
    _psapi.GetProcessMemoryInfo(_kernel32.GetCurrentProcess(), ctypes.byref(c), c.cb)
    return c.WorkingSetSize / 2**20, c.PeakWorkingSetSize / 2**20


def nombre_cpu() -> str:
    if _WINDOWS:
        try:
            import winreg
            with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, r"HARDWARE\DESCRIPTION\System\CentralProcessor\0") as k:
                return winreg.QueryValueEx(k, "ProcessorNameString")[0].strip()
        except OSError:
            pass
    return platform.processor() or "desconocida"


def limitar_procesadores(cantidad: int) -> bool:
    """Deja al proceso usar solo los primeros `cantidad` procesadores lógicos, para acercarse a una CPU más chica."""
    if not _WINDOWS or cantidad <= 0 or cantidad >= (os.cpu_count() or 1):
        return False
    return bool(_kernel32.SetProcessAffinityMask(_kernel32.GetCurrentProcess(), (1 << cantidad) - 1))


def puerto_abierto(puerto: int) -> bool:
    with socket.socket() as s:
        s.settimeout(0.3)
        return s.connect_ex(("127.0.0.1", puerto)) == 0
