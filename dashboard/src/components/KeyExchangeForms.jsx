import { useId, useState } from 'react'
import { base64ByteLength } from './encoding.js'
import { CIPHERTEXT_BYTES, SHARED_SECRET_BYTES } from './keyRules.js'
import { useCall } from './useCall.js'

/**
 * ML-KEM-1024 key exchange in the dashboard: encapsulate and decapsulate through the API.
 *
 * The shared secret is a key. It is kept in component state only (never stored, logged or put in the address),
 * hidden until Show is pressed, hidden again for every new result, and has no Copy button, because a copied
 * secret stays in the clipboard history. It is gone when the key pair's details close.
 */

/** A shared secret, hidden until the person asks to see it. Mount it with key={value} so a new value starts hidden. */
function SharedSecret({ value }) {
  const [shown, setShown] = useState(false)
  const id = useId()
  return (
    <div className="secret">
      <span id={`${id}-label`} className="secret-label">
        Shared secret, 32 bytes, Base64
      </span>
      <div className="secret-row">
        {shown ? (
          <code className="secret-value" aria-labelledby={`${id}-label`} translate="no">
            {value}
          </code>
        ) : (
          <span className="secret-value secret-hidden" aria-label="Shared secret hidden">
            {'•'.repeat(44)}
          </span>
        )}
        <button type="button" className="button-secondary" aria-pressed={shown} onClick={() => setShown(!shown)}>
          {shown ? 'Hide secret' : 'Show secret'}
        </button>
      </div>
    </div>
  )
}

/** Checks that an answer has the sizes FIPS 203 gives, so a broken answer is never shown as a result. */
function wellFormed(result, withCiphertext) {
  return (
    result != null &&
    base64ByteLength(result.sharedSecret ?? '') === SHARED_SECRET_BYTES &&
    (!withCiphertext || base64ByteLength(result.ciphertext ?? '') === CIPHERTEXT_BYTES)
  )
}

const BAD_ANSWER = 'The API sent an answer of the wrong size, so it is not shown. Try again.'

/** onEncapsulated({ ciphertext, sharedSecret }) hands the result to Decapsulate, for the comparison. */
export function EncapsulateForm({ api, keyPair, onEncapsulated, onUnauthorized }) {
  const [result, setResult] = useState(null)
  const [copied, setCopied] = useState(null)
  const { busy, error, setError, run } = useCall(onUnauthorized)

  async function submit(event) {
    event.preventDefault()
    setResult(null)
    setCopied(null)
    const answer = await run(() => api.encapsulate(keyPair.keyPairId))
    if (answer === undefined) return
    if (!wellFormed(answer, true)) {
      setError(BAD_ANSWER)
      return
    }
    const kept = { ciphertext: answer.ciphertext, sharedSecret: answer.sharedSecret }
    setResult(kept)
    onEncapsulated(kept)
  }

  async function copy() {
    try {
      await navigator.clipboard.writeText(result.ciphertext)
      setCopied('Ciphertext copied.')
    } catch {
      setCopied('The browser blocked copying. Select the text and copy it instead.')
    }
  }

  return (
    <form className="action-form" onSubmit={submit} aria-label="Encapsulate a shared secret">
      <p className="detail-hint">
        Makes a new shared secret for this key pair and the ciphertext that carries it. Send the ciphertext to the
        key pair&apos;s owner, who gets the same secret back with Decapsulate. Keep the secret to yourself and use it
        as a key, for example for AES-256-GCM.
      </p>
      <button type="submit" className="button-primary" disabled={busy}>
        {busy ? 'Encapsulating…' : 'Make a shared secret'}
      </button>
      {error && (
        <p className="problem" role="alert">
          {error}
        </p>
      )}
      {result && (
        <div className="action-result">
          <p role="status">Done. ML-KEM-1024 ciphertext, 1568 bytes, Base64:</p>
          <textarea readOnly rows={4} value={result.ciphertext} aria-label="Ciphertext" />
          <div className="detail-actions">
            <button type="button" className="button-secondary" onClick={copy}>
              Copy ciphertext
            </button>
            <span role="status" className="detail-copied">
              {copied}
            </span>
          </div>
          <SharedSecret key={result.sharedSecret} value={result.sharedSecret} />
        </div>
      )}
    </form>
  )
}

/** last: the latest encapsulation for this key pair in this page, or null. */
export function DecapsulateForm({ api, keyPair, last, onUnauthorized }) {
  const id = useId()
  const [ciphertext, setCiphertext] = useState('')
  const [secret, setSecret] = useState(null)
  const { busy, error, setError, run } = useCall(onUnauthorized)

  function change(text) {
    setCiphertext(text)
    setSecret(null)
  }

  async function submit(event) {
    event.preventDefault()
    setSecret(null)
    const pasted = ciphertext.replace(/\s+/g, '')
    const size = base64ByteLength(pasted)
    if (size !== CIPHERTEXT_BYTES) {
      setError(
        size < 0
          ? 'Paste the ciphertext as Base64, as Encapsulate gives it.'
          : `The ciphertext is ${size} bytes. ML-KEM-1024 ciphertexts are exactly ${CIPHERTEXT_BYTES}.`,
      )
      return
    }
    const answer = await run(() => api.decapsulate(keyPair.keyPairId, pasted))
    if (answer === undefined) return
    if (!wellFormed(answer, false)) {
      setError(BAD_ANSWER)
      return
    }
    setSecret(answer.sharedSecret)
  }

  return (
    <form className="action-form" onSubmit={submit} aria-label="Decapsulate a ciphertext">
      <div className="field">
        <label htmlFor={`${id}-ciphertext`}>Ciphertext</label>
        <textarea
          id={`${id}-ciphertext`}
          className="mono"
          aria-describedby={`${id}-ciphertext-hint`}
          rows={4}
          value={ciphertext}
          disabled={busy}
          onChange={(e) => change(e.target.value)}
          spellCheck={false}
        />
        <span id={`${id}-ciphertext-hint`} className="field-hint">
          Base64, 1568 bytes. The private key never leaves the server: it opens the ciphertext there.
        </span>
      </div>
      <div className="detail-actions">
        <button type="submit" className="button-primary" disabled={busy}>
          {busy ? 'Decapsulating…' : 'Get the shared secret'}
        </button>
        {last && (
          <button type="button" className="button-secondary" disabled={busy} onClick={() => change(last.ciphertext)}>
            Use the last ciphertext
          </button>
        )}
      </div>
      {error && (
        <p className="problem" role="alert">
          {error}
        </p>
      )}
      {secret && (
        <div className="action-result">
          <p role="status">Done. The secret this ciphertext carries for this key pair:</p>
          <SharedSecret key={secret} value={secret} />
          {last && (
            <p className={secret === last.sharedSecret ? 'verdict verdict-valid' : 'verdict verdict-invalid'}>
              {secret === last.sharedSecret
                ? 'Same secret as Encapsulate made. Only the ciphertext has to travel between the two sides.'
                : 'Not the same secret as Encapsulate made. A changed ciphertext gives an unrelated secret, by design (FIPS 203).'}
            </p>
          )}
        </div>
      )}
    </form>
  )
}
