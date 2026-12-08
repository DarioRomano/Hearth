import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import '@fontsource-variable/shantell-sans/full.css';
import '@fontsource-variable/atkinson-hyperlegible-next';
import './styles.css';
import { App } from './App';

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <App />
  </StrictMode>,
);
