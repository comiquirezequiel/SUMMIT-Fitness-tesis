// Tests de las utilidades del frontend (npm test): formato de fechas y montos, fechas de una planilla de importación y
// la cola de confirmaciones. Corren en Node, sin navegador.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { formatFecha, formatMoneda, textoVencimiento, diasHasta, hoyIso, celdaCsv } from '../src/utils/formato.js';
import { fechaIso, sociosDePlanilla } from '../src/utils/planilla.js';
import { confirmar, pedirTexto, avisar, registrarConfirmaciones } from '../src/utils/confirmar.js';

test('las fechas de Java se muestran día/mes/año', () => {
  assert.equal(formatFecha('2026-11-05'), '05/11/2026');
  assert.equal(formatFecha('2026-11-05T17:49:00'), '05/11/2026');
  assert.equal(formatFecha(null), '—');
});

test('los montos van con el signo y sin decimales de más', () => {
  assert.match(formatMoneda(16000).replace(/\s/g, ' '), /^\$ 16\.?000$/);
  assert.equal(formatMoneda(null), '$ 0');
});

test('el texto de un vencimiento', () => {
  assert.equal(textoVencimiento(0), 'vence hoy');
  assert.equal(textoVencimiento(1), 'vence en 1 día');
  assert.equal(textoVencimiento(5), 'vence en 5 días');
  assert.equal(textoVencimiento(-1), 'vencida hace 1 día');
  assert.equal(textoVencimiento(null), '');
  assert.equal(diasHasta(hoyIso()), 0);
});

test('las fechas de una planilla se entienden como día/mes/año', () => {
  assert.equal(fechaIso('5/3/2026'), '2026-03-05');
  assert.equal(fechaIso('05.03.26'), '2026-03-05');
  assert.equal(fechaIso('2026-3-5'), '2026-03-05');
  assert.equal(fechaIso('31/13/2026'), null);   // no hay mes 13
  assert.equal(fechaIso('cualquier cosa'), null);
  assert.equal(fechaIso(''), null);
});

test('la planilla de socios no exige el email: si viene, tiene que ser válido', () => {
  const sinColumna = sociosDePlanilla([['Nombre y apellido', 'DNI'], ['Juana Pérez', '30111222']]);
  assert.deepEqual(sinColumna.faltan, []);
  assert.equal(sinColumna.socios.length, 1);
  assert.deepEqual(sinColumna.socios[0].problemas, []);
  assert.equal(sinColumna.socios[0].email, '');

  const conColumna = sociosDePlanilla([
    ['Nombre y apellido', 'DNI', 'Email'],
    ['Juana Pérez', '30111222', ''],
    ['Pedro Gómez', '30111223', 'pedro@'],
    ['Ana Díaz', '30111224', 'Ana@Correo.com'],
  ]);
  assert.deepEqual(conColumna.socios.map((s) => s.problemas), [[], ['Email inválido'], []]);
  assert.equal(conColumna.socios[2].email, 'ana@correo.com');

  assert.deepEqual(sociosDePlanilla([['Email'], ['a@b.com']]).faltan, ['DNI', 'Nombre y apellido']);
});

test('las confirmaciones esperan a que se monte la ventana y se responden de a una', async () => {
  const recibidos = [];
  // Un pedido antes de que exista la ventana queda en espera
  const primera = confirmar('¿Dar de baja a Juan?');
  const desregistrar = registrarConfirmaciones((pedido) => recibidos.push(pedido));
  assert.equal(recibidos.length, 1);
  assert.equal(recibidos[0].peligro, true, 'dar de baja es una acción destructiva: botón en rojo');
  recibidos[0].resolver(true);
  assert.equal(await primera, true);

  const texto = pedirTexto('¿Anular el cobro?', { minimo: 5 });
  assert.equal(recibidos[1].tipo, 'texto');
  assert.equal(recibidos[1].minimo, 5);
  recibidos[1].resolver(null);
  assert.equal(await texto, null);

  const aviso = avisar('El precio se guardó');
  assert.equal(recibidos[2].tipo, 'aviso');
  assert.equal(recibidos[2].peligro, undefined);
  recibidos[2].resolver(true);
  await aviso;

  const comun = confirmar('¿Guardar los cambios?');
  assert.equal(recibidos[3].peligro, false);
  recibidos[3].resolver(false);
  assert.equal(await comun, false);

  // Si la pregunta es sobre cancelar algo, el botón que cierra no dice también "Cancelar"
  const reserva = confirmar('¿Cancelar la reserva de Ana?', { confirmar: 'Sí, cancelar reserva' });
  assert.equal(recibidos[4].confirmar, 'Sí, cancelar reserva');
  assert.equal(recibidos[4].cancelar, 'Volver');
  recibidos[4].resolver(false);
  await reserva;
  // El texto propio del botón que cierra se respeta
  const propia = confirmar('¿Cancelar la reserva de Ana?', { confirmar: 'Sí, cancelar', cancelar: 'No, mantenerla' });
  assert.equal(recibidos[5].cancelar, 'No, mantenerla');
  recibidos[5].resolver(false);
  await propia;
  desregistrar();
});

test('el CSV no deja pasar fórmulas de Excel en los textos', () => {
  assert.equal(celdaCsv('=HYPERLINK("http://x","clic")'), `"'=HYPERLINK(""http://x"",""clic"")"`);
  assert.equal(celdaCsv('+54 11 5555-0000'), `"'+54 11 5555-0000"`);
  assert.equal(celdaCsv('@SUMA(A1)'), `"'@SUMA(A1)"`);
  assert.equal(celdaCsv('Juana Pérez'), '"Juana Pérez"');
  // Los números quedan como números, también los negativos
  assert.equal(celdaCsv(-500), '"-500"');
  assert.equal(celdaCsv(null), '""');
});
