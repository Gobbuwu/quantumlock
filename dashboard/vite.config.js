import { readFileSync } from 'node:fs'
import https from 'node:https'

import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// Content security policy of the production build (KAN-22, R1). Everything the dashboard loads comes from its own
// address: its script, its stylesheet, its fonts, its icon and the /api calls. Nothing else may load, no inline
// script or style runs, no other site may frame the page and forms cannot be sent anywhere else.
// The development server (npm run dev) does not use it, because Vite injects inline scripts there.
export const CONTENT_SECURITY_POLICY = [
  "default-src 'none'",
  "script-src 'self'",
  "style-src 'self'",
  "font-src 'self'",
  "img-src 'self'",
  "connect-src 'self'",
  "base-uri 'none'",
  "form-action 'self'",
  "frame-ancestors 'none'",
].join('; ')

// Sent with every page of the production build (npm run build, then npm run preview).
// To serve dist/ with another web server, send the same headers there.
export const SECURITY_HEADERS = {
  'Content-Security-Policy': CONTENT_SECURITY_POLICY,
  'X-Content-Type-Options': 'nosniff',
  'X-Frame-Options': 'DENY',
  'Referrer-Policy': 'no-referrer',
  'Cross-Origin-Opener-Policy': 'same-origin',
}

// The browser calls /api on the dashboard's own address and Vite forwards it to the backend.
// The browser therefore never makes a cross-origin request, so the backend needs no CORS setting.
// QL_API_TARGET lets the end-to-end test (e2e/run.sh) use a backend on another port.
//
// TLS on this computer (KAN-59, set by demo/start when the settings file has TLS_ENABLED=true):
//   QL_API_CA             PEM file with the backend's certificate. Calls to the backend then go over TLS 1.3 to a
//                         server that holds that certificate's key, and to no other: the usual certificate
//                         authorities are not trusted for it. QL_API_TARGET must then start with https://.
//   QL_TLS_CERTIFICATE    PEM files. With both set, "npm run preview" serves the dashboard itself over HTTPS
//   QL_TLS_PRIVATE_KEY    (TLS 1.3 only) instead of HTTP.
// Returns the proxy setting and the HTTPS setting of the preview server (undefined for plain HTTP).
export function connectionSettings(env) {
  const target = env.QL_API_TARGET || 'http://127.0.0.1:8080'
  const api = { target, changeOrigin: true }
  if (env.QL_API_CA) {
    if (!target.startsWith('https://')) {
      throw new Error('QL_API_CA is for a backend over TLS: QL_API_TARGET must start with https://')
    }
    const ca = readPem(env.QL_API_CA, 'QL_API_CA', 'CERTIFICATE')
    api.agent = new https.Agent({ ca, minVersion: 'TLSv1.3', keepAlive: true })
  }
  let previewHttps
  if (env.QL_TLS_CERTIFICATE || env.QL_TLS_PRIVATE_KEY) {
    if (!env.QL_TLS_CERTIFICATE || !env.QL_TLS_PRIVATE_KEY) {
      throw new Error('Set QL_TLS_CERTIFICATE and QL_TLS_PRIVATE_KEY together, or neither')
    }
    previewHttps = {
      cert: readPem(env.QL_TLS_CERTIFICATE, 'QL_TLS_CERTIFICATE', 'CERTIFICATE'),
      key: readPem(env.QL_TLS_PRIVATE_KEY, 'QL_TLS_PRIVATE_KEY', 'PRIVATE KEY'),
      minVersion: 'TLSv1.3',
    }
  }
  return { apiProxy: { '/api': api }, previewHttps }
}

// Reads a PEM file and checks that it holds what the setting is for, so the private key file is never handed out
// as a certificate. Errors name the setting only, never the path or the content.
function readPem(path, setting, label) {
  let text
  try {
    text = readFileSync(path, 'utf8')
  } catch {
    throw new Error(`The file named by ${setting} could not be read`)
  }
  const holdsKey = text.includes('PRIVATE KEY-----')
  if (!text.includes(`-----BEGIN ${label}-----`) || (label === 'CERTIFICATE' && holdsKey)) {
    throw new Error(`The file named by ${setting} must hold ${label === 'CERTIFICATE' ? 'a certificate and no private key' : 'a private key'} (PEM)`)
  }
  return text
}

const { apiProxy, previewHttps } = connectionSettings(process.env)

export default defineConfig({
  plugins: [react()],
  build: {
    // Keep every file a file: an asset inlined as a data: URL would be blocked by the policy above.
    assetsInlineLimit: 0,
  },
  server: {
    // Only this computer can open the dashboard, like the backend.
    host: '127.0.0.1',
    port: 5173,
    strictPort: true,
    proxy: apiProxy,
  },
  preview: {
    host: '127.0.0.1',
    port: 4173,
    strictPort: true,
    proxy: apiProxy,
    headers: SECURITY_HEADERS,
    https: previewHttps,
  },
  test: {
    environment: 'jsdom',
    setupFiles: './src/test-setup.js',
  },
})
