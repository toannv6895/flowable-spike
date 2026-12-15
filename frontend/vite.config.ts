import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
// @ts-expect-error @types/node chưa cài; vite chạy config bằng Node thật.
// eslint-disable-next-line import/no-unresolved
import process from 'node:process';

// Frontend chính: React 19 + antd/ProComponents (đã gỡ amis/mobx).
// Proxy đích đổi được qua VITE_API_TARGET (vd chạy backend cổng riêng khi
// test song song); mặc định vẫn 8080 như trước.
const apiTarget = process.env.VITE_API_TARGET ?? 'http://localhost:8080';

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: { '/api': apiTarget },
  },
  preview: {
    port: 5173,
    proxy: { '/api': apiTarget },
  },
});
