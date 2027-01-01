import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import App from './App';
import { applyDesignTokens } from './designSystem';
// Chốt integrator F4 (design.md §4.2): ui.css một đường duy nhất ở
// main.tsx, trước styles.css — primitive là nền, CSS theo màn chỉ
// override layout. Không import ui.css trong src/ui/index.ts nữa.
import '@fontsource/be-vietnam-pro/400.css';
import '@fontsource/be-vietnam-pro/500.css';
import '@fontsource/be-vietnam-pro/600.css';
import '@fontsource/be-vietnam-pro/700.css';
import './ui/ui.css';
import './styles.css';

// F1: bơm CSS var từ DS_TOKENS (nguồn token duy nhất) trước render;
// styles.css không còn khối :root định nghĩa biến.
applyDesignTokens();

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <App />
  </StrictMode>,
);
