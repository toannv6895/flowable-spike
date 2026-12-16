import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
// cmmn-moddle@5 ships extensionless ESM (./lib/simple) -> Node cannot import it
// directly; bundling it (noExternal) is the workaround. Finding, see RESULT.md.
export default defineConfig({ plugins: [react()], ssr: { noExternal: true } });
