// Browser test of the dashboard against a real backend and database. Started by e2e/run.sh at the repository
// root, which provides E2E_BASE_URL and E2E_API_KEY. Not part of "npm test".
import { createHash, X509Certificate } from 'node:crypto'
import { readFileSync } from 'node:fs'

import { defineConfig, devices } from '@playwright/test'

// TLS on this computer (KAN-59, e2e/run.sh --tls): the dashboard is served with a certificate no certificate
// authority signed. E2E_TLS_CERTIFICATE names it, and the test browser is told to accept exactly the key in it
// (Chromium's list of public key hashes). Every other certificate is checked as usual: certificate errors are not
// switched off.
const launchArgs = []
if (process.env.E2E_TLS_CERTIFICATE) {
  const publicKey = new X509Certificate(readFileSync(process.env.E2E_TLS_CERTIFICATE)).publicKey
  const hash = createHash('sha256').update(publicKey.export({ type: 'spki', format: 'der' })).digest('base64')
  launchArgs.push(`--ignore-certificate-errors-spki-list=${hash}`)
}

export default defineConfig({
  testDir: '.',
  testMatch: '*.e2e.js',
  // One browser, one test at a time: the database check after the run expects exactly the keys made here.
  workers: 1,
  fullyParallel: false,
  retries: 0,
  reporter: 'list',
  use: {
    baseURL: process.env.E2E_BASE_URL,
    // Traces, videos and screenshots could capture the API key, so none are recorded.
    trace: 'off',
    video: 'off',
    screenshot: 'off',
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'], launchOptions: { args: launchArgs } } }],
})
