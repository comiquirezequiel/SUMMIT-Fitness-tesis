// Tests de apiFetch (npm test): lo que ve recepción cuando no hay respuesta del servidor. Corren en Node, sin navegador:
// fetch y localStorage se reemplazan por versiones de prueba.
import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';

const guardado = new Map();
globalThis.localStorage = {
  getItem: (k) => (guardado.has(k) ? guardado.get(k) : null),
  setItem: (k, v) => guardado.set(k, String(v)),
  removeItem: (k) => guardado.delete(k),
};
globalThis.window = { location: { pathname: '/caja', href: '/caja' } };

const { apiFetch, pedirJson, ErrorDeRed } = await import('../src/services/api.js');
const { esErrorDeConexion } = await import('../src/utils/conexion.js');

beforeEach(() => {
  guardado.clear();
  guardado.set('token', 'token-de-prueba');
});

test('agrega el token y el tipo de contenido', async () => {
  let pedido;
  globalThis.fetch = async (url, opciones) => {
    pedido = { url, opciones };
    return new Response('{}', { status: 200 });
  };
  await apiFetch('/planes', { method: 'POST', body: JSON.stringify({ a: 1 }) });
  assert.equal(pedido.url, '/api/planes');
  assert.equal(pedido.opciones.headers.Authorization, 'Bearer token-de-prueba');
  assert.equal(pedido.opciones.headers['Content-Type'], 'application/json');
});

test('sin conexión da un mensaje claro y no "Failed to fetch"', async () => {
  globalThis.fetch = async () => { throw new TypeError('Failed to fetch'); };
  await assert.rejects(apiFetch('/socios'), (error) => {
    assert.ok(error instanceof ErrorDeRed);
    assert.ok(esErrorDeConexion(error), 'sigue siendo un error de conexión para las pantallas que ya lo detectaban');
    assert.match(error.message, /No se pudo conectar con el servidor/);
    assert.doesNotMatch(error.message, /Failed to fetch/);
    return true;
  });
});

test('si se corta un cobro, avisa que no se sabe si quedó registrado', async () => {
  globalThis.fetch = async () => { throw new TypeError('Failed to fetch'); };
  await assert.rejects(apiFetch('/pagos', { method: 'POST', body: '{}' }), /No se sabe si el cobro quedó registrado/);
  // Una consulta de pagos no es un cobro: no lleva esa advertencia
  await assert.rejects(apiFetch('/pagos/resumen'), (error) => !/No se sabe si el cobro/.test(error.message));
});

test('pasado el tiempo máximo corta el pedido', async () => {
  globalThis.fetch = (url, { signal }) => new Promise((_, rechazar) => {
    signal.addEventListener('abort', () => rechazar(new DOMException('Abortado', 'AbortError')));
  });
  await assert.rejects(apiFetch('/socios', { tiempoMaximo: 30 }), (error) => {
    assert.ok(error instanceof ErrorDeRed);
    assert.equal(error.tardoDemasiado, true);
    assert.match(error.message, /tardó demasiado/);
    return true;
  });
});

test('una cancelación pedida por la pantalla no se muestra como error de red', async () => {
  globalThis.fetch = (url, { signal }) => new Promise((_, rechazar) => {
    signal.addEventListener('abort', () => rechazar(new DOMException('Abortado', 'AbortError')));
  });
  const control = new AbortController();
  const pedido = apiFetch('/socios', { signal: control.signal });
  control.abort();
  await assert.rejects(pedido, (error) => !(error instanceof ErrorDeRed));
});

test('pedirJson devuelve el mensaje del backend y su estado', async () => {
  globalThis.fetch = async () => new Response(JSON.stringify({ error: 'El plan está desactivado' }), { status: 400 });
  await assert.rejects(pedirJson('/pagos/presupuesto', { method: 'POST', body: '{}' }), (error) => {
    assert.equal(error.message, 'El plan está desactivado');
    assert.equal(error.status, 400);
    return true;
  });
  globalThis.fetch = async () => new Response(JSON.stringify({ error: 'Error de validación', detalles: { precioBase: 'El precio debe ser mayor a cero' } }), { status: 400 });
  await assert.rejects(pedirJson('/planes', { method: 'POST', body: '{}' }), /El precio debe ser mayor a cero/);
});
