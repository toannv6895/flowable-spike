import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// Frontend chính: React 19 + antd/ProComponents (đã gỡ amis/mobx).
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: { '/api': 'http://localhost:8080' },
  },
  preview: {
    port: 5173,
    proxy: { '/api': 'http://localhost:8080' },
  },
});
