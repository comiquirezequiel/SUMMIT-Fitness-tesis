// Tests de persistencia del análisis de certificados con IA (navegación, F5 con sessionStorage y aviso al terminar).
import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';

const local = new Map();
const sesion = new Map();
globalThis.localStorage = {
  getItem: (k) => (local.has(k) ? local.get(k) : null),
  setItem: (k, v) => local.set(k, String(v)),
  removeItem: (k) => local.delete(k),
};
globalThis.sessionStorage = {
  getItem: (k) => (sesion.has(k) ? sesion.get(k) : null),
  setItem: (k, v) => sesion.set(k, String(v)),
  removeItem: (k) => sesion.delete(k),
};
globalThis.window = { location: { pathname: '/socios/aptos', href: '/socios/aptos' } };

const {
  CLAVE_STORAGE_IA,
  _reiniciarStoreLecturasIaParaTests,
  actualizarPatologiasLectura,
  cancelarAnalisisActivos,
  hidratarLecturasIa,
  iniciarAnalisisCertificado,
  limpiarLecturaCertificado,
  obtenerMapaLecturasIa,
  suscribirAvisosIa,
} = await import('../src/services/ia.js');

beforeEach(() => {
  local.clear();
  local.set('token', 'token-de-prueba');
  sesion.clear();
  _reiniciarStoreLecturasIaParaTests();
});

test('completa un análisis en segundo plano, persiste en sessionStorage y emite el aviso final', async () => {
  const avisos = [];
  const desuscribir = suscribirAvisosIa((ev) => avisos.push(ev));

  globalThis.fetch = async (url) => {
    if (url.endsWith('/analizar')) {
      return new Response(JSON.stringify({
        idLectura: 'lec-101',
        estado: 'COMPLETA',
        observacionesSugeridas: 'Hipertensión arterial',
        patologias: ['Hipertensión arterial'],
        restricciones: [],
      }), { status: 200 });
    }
    throw new Error(`URL inesperada: ${url}`);
  };

  await iniciarAnalisisCertificado(9, 42, { nombreSocio: 'Santiago Aguirre', rutaOrigen: '/socios/aptos' });

  const entrada = obtenerMapaLecturasIa()['42'];
  assert.ok(entrada);
  assert.equal(entrada.analizando, false);
  assert.equal(entrada.analisis.patologias, 'Hipertensión arterial');
  assert.ok(sesion.has(CLAVE_STORAGE_IA), 'queda guardado en sessionStorage para sobrevivir a F5');

  assert.equal(avisos.length, 1);
  assert.equal(avisos[0].ok, true);
  assert.equal(avisos[0].nombreSocio, 'Santiago Aguirre');
  assert.equal(avisos[0].rutaOrigen, '/socios/aptos');

  actualizarPatologiasLectura(42, 'Hipertensión arterial, lumbalgia');
  assert.equal(JSON.parse(sesion.get(CLAVE_STORAGE_IA))['42'].analisis.patologias, 'Hipertensión arterial, lumbalgia');

  limpiarLecturaCertificado(42);
  assert.equal(obtenerMapaLecturasIa()['42'], undefined);
  assert.equal(sesion.has(CLAVE_STORAGE_IA), false);
  desuscribir();
});

test('retoma el seguimiento tras un F5 (hidratarLecturasIa) y avisa al completarse', async () => {
  sesion.set(CLAVE_STORAGE_IA, JSON.stringify({
    77: {
      idCertificado: 77,
      idSocio: 12,
      nombreSocio: 'Lucia Fernandez',
      rutaOrigen: '/socios/aptos',
      idLectura: 'lec-f5',
      iniciadoEn: Date.now() - 15_000,
      analizando: true,
      analisis: null,
      error: '',
    },
  }));

  globalThis.fetch = async (url) => {
    assert.equal(url, '/api/ia/lecturas/lec-f5');
    return new Response(JSON.stringify({
      idLectura: 'lec-f5',
      estado: 'COMPLETA',
      observacionesSugeridas: 'Asma bronquial',
      patologias: ['Asma bronquial'],
      restricciones: [],
    }), { status: 200 });
  };

  let resuelto;
  const promesaAviso = new Promise((ok) => { resuelto = ok; });
  const desuscribir = suscribirAvisosIa((ev) => resuelto(ev));

  hidratarLecturasIa();
  const aviso = await promesaAviso;

  assert.equal(aviso.ok, true);
  assert.equal(aviso.idCertificado, 77);
  assert.equal(aviso.nombreSocio, 'Lucia Fernandez');
  assert.equal(obtenerMapaLecturasIa()['77'].analizando, false);
  assert.equal(obtenerMapaLecturasIa()['77'].analisis.patologias, 'Asma bronquial');
  desuscribir();
});

test('cancelarAnalisisActivos detiene el polling, limpia sessionStorage y envía DELETE al backend', async () => {
  const avisos = [];
  const desuscribir = suscribirAvisosIa((ev) => avisos.push(ev));
  const llamadasDelete = [];
  let recibioIdLectura;
  const promesaId = new Promise((ok) => { recibioIdLectura = ok; });

  globalThis.fetch = async (url, opciones = {}) => {
    const metodo = (opciones.method || 'GET').toUpperCase();
    if (metodo === 'POST' && url.endsWith('/analizar')) {
      setTimeout(() => recibioIdLectura(), 0);
      return new Response(JSON.stringify({ idLectura: 'lec-cancelar-1', estado: 'LEYENDO' }), { status: 200 });
    }
    if (metodo === 'DELETE' && url === '/api/ia/lecturas/lec-cancelar-1') {
      llamadasDelete.push(url);
      return new Response(null, { status: 204 });
    }
    if (metodo === 'GET' && url === '/api/ia/lecturas/lec-cancelar-1') {
      return new Response(JSON.stringify({ idLectura: 'lec-cancelar-1', estado: 'LEYENDO' }), { status: 200 });
    }
    throw new Error(`Llamada inesperada: ${metodo} ${url}`);
  };

  const tarea = iniciarAnalisisCertificado(4, 99, { nombreSocio: 'Mateo Sosa', rutaOrigen: '/socios/aptos' });
  await promesaId;
  await new Promise((r) => setTimeout(r, 15));

  assert.equal(obtenerMapaLecturasIa()['99']?.analizando, true);
  assert.equal(obtenerMapaLecturasIa()['99']?.idLectura, 'lec-cancelar-1');

  await cancelarAnalisisActivos();
  await tarea;

  assert.deepEqual(llamadasDelete, ['/api/ia/lecturas/lec-cancelar-1']);
  assert.equal(obtenerMapaLecturasIa()['99'], undefined);
  assert.equal(sesion.has(CLAVE_STORAGE_IA), false);
  assert.equal(avisos.length, 0, 'cancelar manualmente no debe disparar un aviso de error');
  desuscribir();
});
