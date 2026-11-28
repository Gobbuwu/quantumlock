import { useState } from 'react'
import { isWellFormedApiKey } from '../api/apiKey.js'
import { describeError } from '../api/client.js'

/**
 * Asks for the team's API key and checks it with the API before showing any keys (task 4.2).
 * The key is masked on screen (KAN-34): Show reveals it only while the person wants to check what they pasted, and
 * the field hides it again when the form is sent.
 *
 * The field is a text field masked with CSS, not a password field (KAN-39). Browsers offer to save whatever is typed
 * into a password field as a login, whatever autocomplete says, and an API key does not belong in a password
 * manager. Without a password field there is no login form for them to save.
 */
export default function ApiKeyForm({ api, keyStore, onAccepted, notice }) {
  const [value, setValue] = useState('')
  const [remember, setRemember] = useState(false)
  const [visible, setVisible] = useState(false)
  const [busy, setBusy] = useState(false)
  const [problem, setProblem] = useState(null)

  async function handleSubmit(event) {
    event.preventDefault()
    setVisible(false)
    const key = value.trim()
    if (!isWellFormedApiKey(key)) {
      setProblem('That is not a QuantumLock API key. A key starts with ql_test_ and is 51 characters long.')
      return
    }
    setBusy(true)
    setProblem(null)
    keyStore.set(key, remember)
    try {
      await api.listKeys({ limit: 1 })
      setValue('')
      onAccepted()
    } catch (error) {
      keyStore.clear()
      setProblem(describeError(error))
    } finally {
      setBusy(false)
    }
  }

  return (
    <form className="panel api-key" onSubmit={handleSubmit} aria-labelledby="api-key-title">
      <h2 id="api-key-title">Enter your API key</h2>
      {notice && (
        <p className="problem" role="alert">
          {notice}
        </p>
      )}
      <p className="note">
        The dashboard sends it to the API with every request. Issue one with the backend’s{' '}
        <code>issue-api-key</code> command (see the README). It is shown only once when it is issued.
      </p>
      <div className="field">
        <label htmlFor="api-key-input">API key</label>
        <div className="field-row">
          <input
            id="api-key-input"
            type="text"
            className={visible ? undefined : 'masked'}
            name="api-key"
            autoComplete="off"
            autoCapitalize="off"
            autoCorrect="off"
            spellCheck={false}
            value={value}
            onChange={(event) => setValue(event.target.value)}
            disabled={busy}
            required
          />
          <button
            type="button"
            className="button-secondary"
            aria-controls="api-key-input"
            onClick={() => setVisible((shown) => !shown)}
            disabled={busy}
          >
            {visible ? 'Hide' : 'Show'}
          </button>
        </div>
      </div>
      <label className="check">
        <input type="checkbox" checked={remember} onChange={(event) => setRemember(event.target.checked)} />
        <span>Remember until this browser tab is closed</span>
      </label>
      <div className="generate-actions">
        <button type="submit" className="button-primary" disabled={busy}>
          {busy ? 'Checking…' : 'Use this key'}
        </button>
      </div>
      {problem && (
        <p className="problem" role="alert">
          {problem}
        </p>
      )}
    </form>
  )
}
