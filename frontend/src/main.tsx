import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { BrowserRouter } from 'react-router';
import { ApiError, ensureCsrf } from './lib/api';
import App from './App';
import { apply } from './lib/prefs';
import { keepSnapshot, restoreSnapshot } from './lib/snapshot';
import { flush } from './lib/outbox';
import { wakeServer } from './lib/wake';
import WakeNote from './components/WakeNote';
import './styles/app.css';

const client = new QueryClient({
  defaultOptions: {
    queries: {
      retry: (n, e) => !(e instanceof ApiError && e.status < 500) && n < 2,
      refetchOnWindowFocus: true,
    },
  },
});

// Start a sleeping server right away, while the page is still drawing.
wakeServer();
apply();
restoreSnapshot(client);
keepSnapshot(client);
ensureCsrf();

// Send anything added offline as soon as the connection is back, and every so often anyway.
window.addEventListener('online', () => flush().then((n) => { if (n) client.invalidateQueries(); }));
setInterval(() => flush().then((n) => { if (n) client.invalidateQueries(); }), 30_000);

if (import.meta.env.PROD && 'serviceWorker' in navigator) {
  window.addEventListener('load', () => navigator.serviceWorker.register('/sw.js').catch(() => undefined));
}

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <QueryClientProvider client={client}>
      <WakeNote />
      <BrowserRouter>
        <App />
      </BrowserRouter>
    </QueryClientProvider>
  </StrictMode>,
);
