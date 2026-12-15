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
  preview: { port: 5176, proxy: { '/api': 'http://localhost:18081' } },
  server: {
    port: 5176,
    proxy: {
      '/api': 'http://localhost:18081',
    },
  },
});
