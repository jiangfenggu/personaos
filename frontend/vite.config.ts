import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:7824',
        // Preserve the browser host so console session origin checks also work on localhost.
        changeOrigin: false
      }
    }
  }
});
