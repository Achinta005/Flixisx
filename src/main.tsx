import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { createRoot } from 'react-dom/client'
import { HashRouter, Route, Routes } from 'react-router-dom'
import { App, DefaultRoute } from './app'
import { ApiError } from './platform/client'
import './styles.css'

if (/^#(?:music|movies)\//.test(location.hash)) history.replaceState(null, '', `#/${location.hash.slice(1)}`)

const cache = new QueryClient({ defaultOptions: { queries: {
  staleTime: 30_000,
  retry: (count, error) => count < 1 && (!(error instanceof ApiError) || !error.status || error.status >= 500),
} } })

createRoot(document.getElementById('root')!).render(
  <QueryClientProvider client={cache}>
    <HashRouter><Routes><Route path="/" element={<DefaultRoute />} /><Route path="/:mode/*" element={<App />} /></Routes></HashRouter>
  </QueryClientProvider>,
)
