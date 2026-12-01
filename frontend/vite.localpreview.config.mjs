// Local-only preview: separate port, proxied to the LOCAL preview backend (18080), never to the live backend on 8080.
import react from '@vitejs/plugin-react'
export default {
  plugins: [react()],
  server: { port: 15173, strictPort: true, proxy: { '/api': 'http://localhost:18080', '/actuator': 'http://localhost:18080' } },
}
