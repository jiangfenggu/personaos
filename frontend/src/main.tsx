import React from 'react';
import ReactDOM from 'react-dom/client';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import App from './App';
import './styles.css';
import './console-overrides.css';
import './workbench.css';
import './console-experience.css';

const queryClient = new QueryClient({ defaultOptions: { queries: {
  retry: (failures, error) => {
    const status = (error as { status?: number }).status;
    return ![400, 401, 403, 404, 409].includes(status ?? 0) && failures < 1;
  }
} } });

ReactDOM.createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <QueryClientProvider client={queryClient}>
      <App />
    </QueryClientProvider>
  </React.StrictMode>
);
