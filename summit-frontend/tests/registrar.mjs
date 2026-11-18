// Se carga antes de los tests (ver "test" en package.json) y activa resolver.mjs
import { register } from 'node:module';

register('./resolver.mjs', import.meta.url);
