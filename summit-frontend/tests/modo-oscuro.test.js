// El modo oscuro invierte los tonos claros (50-200) y oscuros (700-950) de cada color (index.css, bloque .dark): los
// medios (300-600) y los tokens de botón (exito, alerta, info, peligro) quedan iguales. Un texto blanco sobre un fondo
// que se invierte deja de leerse en modo oscuro (pasó con el botón rojo de las confirmaciones: bg-rose-700 quedaba
// rosado claro). Esta prueba recorre las pantallas y falla si aparece esa combinación, o un hover:bg-*-700 con texto
// blanco que no tenga su regla en index.css.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const RAIZ = fileURLToPath(new URL('../src/', import.meta.url));
const TONOS_QUE_SE_INVIERTEN = /^(50|100|200|700|800|900|950)$/;
// Fondos oscuros que index.css deja oscuros a propósito en modo oscuro
const FONDOS_FIJOS = new Set(['slate-800', 'slate-900', 'gray-800', 'gray-900']);

const archivos = (carpeta) => readdirSync(carpeta).flatMap((nombre) => {
  const ruta = join(carpeta, nombre);
  return statSync(ruta).isDirectory() ? archivos(ruta) : /\.jsx?$/.test(nombre) ? [ruta] : [];
});

const css = readFileSync(join(RAIZ, 'index.css'), 'utf8');
const hoversConRegla = new Set([...css.matchAll(/\.dark \.hover\\:bg-([a-z]+-\d+):hover/g)].map((m) => m[1]));

test('ningún texto blanco queda sobre un fondo que se invierte en modo oscuro', () => {
  const problemas = [];
  for (const archivo of archivos(RAIZ)) {
    readFileSync(archivo, 'utf8').split('\n').forEach((linea, i) => {
      // Cada texto entre comillas o backticks de la línea es (casi siempre) una lista de clases
      for (const [clases] of linea.matchAll(/(['"`])(?:(?!\1).)*\1/g)) {
        if (!/(^|[\s'"`])text-white([\s'"`]|$)/.test(clases)) continue;
        for (const [, prefijo, color, tono] of clases.matchAll(/(^|[\s'"`])bg-([a-z]+)-(\d+)(?=[\s'"`/]|$)/g)) {
          if (prefijo === undefined || !TONOS_QUE_SE_INVIERTEN.test(tono) || FONDOS_FIJOS.has(`${color}-${tono}`)) continue;
          if (['bordo', 'bronce'].includes(color) && Number(tono) >= 300) continue; // la marca solo invierte 50-200
          problemas.push(`${archivo.replace(RAIZ, '')}:${i + 1} bg-${color}-${tono} con text-white`);
        }
        for (const [, color] of clases.matchAll(/hover:bg-([a-z]+-(?:700|800|900|950))(?=[\s'"`/]|$)/g)) {
          const deLaMarca = /^(bordo|bronce)-/.test(color); // la marca solo invierte 50-200
          if (!hoversConRegla.has(color) && !FONDOS_FIJOS.has(color) && !deLaMarca) problemas.push(`${archivo.replace(RAIZ, '')}:${i + 1} hover:bg-${color} sin regla en .dark`);
        }
      }
    });
  }
  assert.deepEqual(problemas, [], `Usar un tono 300-600 o un token (bg-exito, bg-peligro...):\n${problemas.join('\n')}`);
});
