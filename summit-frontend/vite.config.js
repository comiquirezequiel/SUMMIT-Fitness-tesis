import { readdirSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'
import { defineConfig } from 'vite'

// La lista de archivos de public/gym-exercises, como módulo "virtual:gifs-ejercicios". Antes se armaba con
// import.meta.glob('/public/gym-exercises/...'): Vite empaquetaba cada GIF con un código en el nombre y, además,
// copiaba la carpeta public tal cual, así que el build llevaba los 20 MB de GIF dos veces. Acá solo viajan los nombres;
// los archivos se sirven una vez, desde /gym-exercises/. Los de ejercicios ahora son WebM (ver MediaEjercicio.jsx).
const gifsDeEjercicios = () => {
  const ID = 'virtual:gifs-ejercicios'
  const carpeta = fileURLToPath(new URL('./public/gym-exercises', import.meta.url))
  const listar = () => {
    try {
      const archivos = readdirSync(carpeta)
      // El .jpg que acompaña a un video es su miniatura, no una demostración aparte
      const videos = new Set(archivos.filter((a) => /\.webm$/i.test(a)).map((a) => a.replace(/\.webm$/i, '')))
      return archivos
        .filter((archivo) => /\.(gif|webm|mp4|webp|png|jpe?g)$/i.test(archivo))
        .filter((archivo) => !(/\.jpe?g$/i.test(archivo) && videos.has(archivo.replace(/\.jpe?g$/i, ''))))
        .sort()
    } catch {
      return []
    }
  }
  return {
    name: 'summit-gifs-ejercicios',
    resolveId: (id) => (id === ID ? `\0${ID}` : null),
    load: (id) => (id === `\0${ID}` ? `export default ${JSON.stringify(listar())}` : null),
    // En desarrollo, al agregar o sacar un GIF la lista se vuelve a armar
    configureServer(server) {
      server.watcher.add(carpeta)
      const refrescar = (archivo) => {
        if (!archivo.startsWith(carpeta)) return
        const modulo = server.moduleGraph.getModuleById(`\0${ID}`)
        if (modulo) server.moduleGraph.invalidateModule(modulo)
        server.ws.send({ type: 'full-reload' })
      }
      server.watcher.on('add', refrescar)
      server.watcher.on('unlink', refrescar)
    },
  }
}

// https://vite.dev/config/
export default defineConfig({
  plugins: [react(), tailwindcss(), gifsDeEjercicios()],
  server: {
    // El frontend le habla al backend por /api en su misma dirección: en desarrollo, Vite lo deriva al 8080.
    proxy: {
      '/api': {
        // SUMMIT_BACKEND_URL: otro backend (por ejemplo, uno de prueba en otro puerto); por defecto, el de la PC
        target: process.env.SUMMIT_BACKEND_URL || 'http://localhost:8080',
        // Le pasa al backend la IP real de quien pide (la usa el limitador de pedidos)
        xfwd: true,
        // Para el navegador el pedido es del mismo sitio. Sin el encabezado Origin, el backend no lo trata como
        // un pedido de otro sitio (CORS) y no lo rechaza cuando se entra desde otra PC de la red.
        configure: (proxy) => {
          proxy.on('proxyReq', (proxyReq) => proxyReq.removeHeader('origin'))
        },
      },
    },
  },
})
