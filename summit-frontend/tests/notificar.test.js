// Tests de los avisos de toda la app (npm test): qué se va solo, qué queda hasta cerrarlo y qué pasa con los que llegan
// antes de que se monte el componente. Corren en Node, sin navegador.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { notificar, registrarNotificaciones, duracionPara, DURACION_MS } from '../src/utils/notificar.js';
import { esVideo } from '../src/utils/media.js';

test('los éxitos se van solos y los errores quedan hasta cerrarlos', () => {
  const recibidos = [];
  // Un aviso antes de que exista el componente queda en espera
  notificar.exito('Cobro registrado');
  const desregistrar = registrarNotificaciones((aviso) => recibidos.push(aviso));
  assert.equal(recibidos.length, 1);
  assert.equal(recibidos[0].tipo, 'exito');
  assert.equal(recibidos[0].duracion, DURACION_MS);

  notificar.error('No se pudo anular el cobro');
  notificar.alerta('Quedó dado de baja solo en el sistema');
  notificar.info('El PDF se abrió en otra pestaña');
  assert.deepEqual(recibidos.map((a) => [a.tipo, a.duracion === null]),
    [['exito', false], ['error', true], ['alerta', true], ['info', false]]);
  desregistrar();
});

test('un texto largo se queda más tiempo, hasta 10 segundos', () => {
  assert.equal(duracionPara('Listo'), 4000);
  assert.equal(duracionPara('x'.repeat(150)), 7500);
  assert.equal(duracionPara('x'.repeat(1000)), 10000);
});

test('sin texto no se muestra nada', () => {
  const recibidos = [];
  const desregistrar = registrarNotificaciones((aviso) => recibidos.push(aviso));
  notificar.exito('');
  notificar.error(null);
  notificar.info(undefined);
  assert.equal(recibidos.length, 0);
  desregistrar();
});

test('las demostraciones en video se reconocen por la extensión', () => {
  assert.equal(esVideo('/gym-exercises/dominadas.webm'), true);
  assert.equal(esVideo('/api/ejercicios/media/media-1.mp4?v=2'), true);
  assert.equal(esVideo('https://fitcron.com/x_720.gif'), false);
  assert.equal(esVideo(null), false);
});

test('los videos del catálogo tienen una miniatura fija; los subidos y los GIF no', async () => {
  const { miniaturaDe } = await import('../src/utils/media.js');
  assert.equal(miniaturaDe('/ejercicios/press_de_banca_plano.webm'), '/ejercicios/press_de_banca_plano.jpg');
  assert.equal(miniaturaDe('/gym-exercises/dominadas.webm'), '/gym-exercises/dominadas.jpg');
  assert.equal(miniaturaDe('/api/ejercicios/media/media-1.webm'), null);
  assert.equal(miniaturaDe('https://fitcron.com/x_720.gif'), null);
});
