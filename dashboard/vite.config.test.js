// @vitest-environment node
// The connection settings of vite.config.js (KAN-59): which backend the /api proxy talks to, whom it trusts, and
// whether the dashboard itself is served over HTTPS. The PEM files here are stand-ins, not real keys.
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import https from 'node:https'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

import { afterAll, beforeAll, describe, expect, it } from 'vitest'

import { connectionSettings } from './vite.config.js'

const CERTIFICATE = '-----BEGIN CERTIFICATE-----\nc3RhbmQtaW4=\n-----END CERTIFICATE-----\n'
const PRIVATE_KEY = '-----BEGIN PRIVATE KEY-----\nc3RhbmQtaW4ta2V5\n-----END PRIVATE KEY-----\n'

let dir, certFile, keyFile
beforeAll(() => {
  dir = mkdtempSync(join(tmpdir(), 'ql-vite-'))
  certFile = join(dir, 'cert.pem')
  keyFile = join(dir, 'key.pem')
  writeFileSync(certFile, CERTIFICATE)
  writeFileSync(keyFile, PRIVATE_KEY)
})
afterAll(() => rmSync(dir, { recursive: true, force: true }))

describe('connectionSettings', () => {
  it('uses plain HTTP on this computer when nothing is set', () => {
    const { apiProxy, previewHttps } = connectionSettings({})
    expect(apiProxy['/api']).toEqual({ target: 'http://127.0.0.1:8080', changeOrigin: true })
    expect(previewHttps).toBeUndefined()
  })

  it('trusts only the given certificate for the backend, over TLS 1.3', () => {
    const { apiProxy } = connectionSettings({ QL_API_TARGET: 'https://127.0.0.1:8080', QL_API_CA: certFile })
    const agent = apiProxy['/api'].agent
    expect(agent).toBeInstanceOf(https.Agent)
    expect(agent.options.ca).toBe(CERTIFICATE)
    expect(agent.options.minVersion).toBe('TLSv1.3')
    // The check of the server's certificate is never switched off.
    expect(agent.options.rejectUnauthorized).not.toBe(false)
    expect(apiProxy['/api'].secure).not.toBe(false)
  })

  it('refuses a certificate for a backend over plain HTTP', () => {
    expect(() => connectionSettings({ QL_API_CA: certFile })).toThrow('must start with https://')
    expect(() => connectionSettings({ QL_API_TARGET: 'http://127.0.0.1:8080', QL_API_CA: certFile })).toThrow('https://')
  })

  it('serves the dashboard over HTTPS, TLS 1.3 only, when given a certificate and its key', () => {
    const { previewHttps } = connectionSettings({ QL_TLS_CERTIFICATE: certFile, QL_TLS_PRIVATE_KEY: keyFile })
    expect(previewHttps).toEqual({ cert: CERTIFICATE, key: PRIVATE_KEY, minVersion: 'TLSv1.3' })
  })

  it('wants the certificate and the key together', () => {
    expect(() => connectionSettings({ QL_TLS_CERTIFICATE: certFile })).toThrow('together')
    expect(() => connectionSettings({ QL_TLS_PRIVATE_KEY: keyFile })).toThrow('together')
  })

  it('never takes the private key file as a certificate, and names no path', () => {
    for (const env of [
      { QL_API_TARGET: 'https://127.0.0.1:8080', QL_API_CA: keyFile },
      { QL_TLS_CERTIFICATE: keyFile, QL_TLS_PRIVATE_KEY: keyFile },
      { QL_TLS_CERTIFICATE: certFile, QL_TLS_PRIVATE_KEY: certFile },
      { QL_TLS_CERTIFICATE: join(dir, 'missing.pem'), QL_TLS_PRIVATE_KEY: keyFile },
    ]) {
      let message = ''
      try {
        connectionSettings(env)
      } catch (e) {
        message = e.message
      }
      expect(message).toMatch(/^The file named by QL_/)
      expect(message).not.toContain(dir)
      expect(message).not.toContain('c3RhbmQ')
    }
  })
})
