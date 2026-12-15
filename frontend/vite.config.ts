import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import { resolve } from 'node:path';

// Branch spike-antd: chỉ build entry spike.html (antd renderer) để đo bundle
// sạch; App amis cũ không còn dependency amis/mobx nên không build ở đây.
export default defineConfig({
  plugins: [react()],
  build: {
    rollupOptions: { input: { spike: resolve(__dirname, 'spike.html') } },
  },
  server: {
    port: 5174,
    proxy: { '/api': 'http://localhost:18081' },
  },
  preview: {
    port: 5174,
    proxy: { '/api': 'http://localhost:18081' },
  },
});
