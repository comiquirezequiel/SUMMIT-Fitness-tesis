// Modo oscuro antes de pintar la página (ver src/services/tema.js). Va en un archivo aparte, y no dentro de
// index.html, para que la política de seguridad de contenido (CSP del Caddyfile) no tenga que permitir scripts
// escritos dentro de la página.
try {
  var tema = localStorage.getItem('summit.tema');
  if (tema === 'oscuro' || (!tema && matchMedia('(prefers-color-scheme: dark)').matches)) {
    document.documentElement.classList.add('dark');
  }
} catch { /* sin acceso a localStorage: queda el tema claro */ }
