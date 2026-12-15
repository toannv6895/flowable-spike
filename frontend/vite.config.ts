import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig({
  plugins: [react()],
  css: {
    preprocessorOptions: {
      // SCSS của amis-ui dùng @import cũ; tắt cảnh báo deprecation của dependency.
      scss: { quietDeps: true, silenceDeprecations: ['import'] },
    },
  },
  server: {
    port: 5173,
    proxy: {
      '/api': 'http://localhost:8080',
    },
  },
});
