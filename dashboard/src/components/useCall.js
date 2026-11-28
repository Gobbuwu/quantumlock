import { useState } from 'react'
import { describeError } from '../api/client.js'

/** Runs an API call with a busy flag and turns failures into a sentence. A refused API key goes to onUnauthorized. */
export function useCall(onUnauthorized) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState(null)
  async function run(call) {
    setBusy(true)
    setError(null)
    try {
      return await call()
    } catch (e) {
      if (e?.code === 'unauthorized' && onUnauthorized) {
        onUnauthorized()
        return undefined
      }
      setError(describeError(e))
      return undefined
    } finally {
      setBusy(false)
    }
  }
  return { busy, error, setError, run }
}
