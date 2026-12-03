import { readFileSync } from 'node:fs'
import tailwindcss from '@tailwindcss/vite'
import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: {
    // HTTPS so this dev server is same-scheme with the backend
    // (https://localhost:8443): Chrome's schemeful same-site treatment
    // otherwise blocks the SameSite=Lax session cookie on cross-origin
    // fetches here, even with CORS configured correctly (M2 step 4).
    // Reuses the same mkcert-generated cert backend/run-local*.ps1 already
    // trusts on this machine — see backend/src/main/resources/local/
    // localhost.p12's comment. local/*.pem is gitignored.
    https: {
      key: readFileSync('./local/localhost-key.pem'),
      cert: readFileSync('./local/localhost-cert.pem'),
    },
  },
})
