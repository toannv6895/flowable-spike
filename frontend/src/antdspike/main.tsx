import React from 'react';
import { createRoot } from 'react-dom/client';
import AntdSpikePanel from './AntdSpikePanel';

createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <AntdSpikePanel />
  </React.StrictMode>,
);
