import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// In development the API runs separately (`go run .` in server/, port 8090).
export default defineConfig({
  plugins: [react()],
  // Relative asset paths, resolved against the <base> in index.html: the app
  // works both at / and under /hearth/.
  base: './',
  server: {
    proxy: { '/api': { target: 'http://127.0.0.1:8090', ws: true } },
  },
});
