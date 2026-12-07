// Used by demo/start.sh and demo\start.ps1 when TLS is on (KAN-59):
//
//   node demo/tls-check.mjs URL CERTIFICATE_FILE
//
// Exits with 0 when URL answers 200 over TLS 1.3 from a server that holds the key of the certificate in
// CERTIFICATE_FILE, and with 1 otherwise. Only that certificate is trusted: the usual certificate authorities are
// not, so no other server can pass. Node.js is used because it is needed for the dashboard anyway and behaves the
// same on Windows, macOS and Linux. Prints nothing.
//
//   node demo/tls-check.mjs --fingerprint CERTIFICATE_FILE
//
// Prints the SHA-256 fingerprint of the certificate, to compare with the one a browser shows for the page.
import { X509Certificate } from 'node:crypto'
import { readFileSync } from 'node:fs'
import https from 'node:https'

const [url, certificateFile] = process.argv.slice(2)
if (url === '--fingerprint') {
  try {
    console.log(new X509Certificate(readFileSync(certificateFile)).fingerprint256)
    process.exit(0)
  } catch {
    process.exit(1)
  }
}
if (!url || !url.startsWith('https://') || !certificateFile) process.exit(2)
try {
  const request = https.get(
    url,
    { ca: readFileSync(certificateFile), minVersion: 'TLSv1.3', agent: false, timeout: 2000 },
    (response) => {
      response.resume()
      response.on('end', () => process.exit(response.statusCode === 200 ? 0 : 1))
    },
  )
  request.on('timeout', () => request.destroy())
  request.on('error', () => process.exit(1))
} catch {
  process.exit(1)
}
