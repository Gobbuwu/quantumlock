import { useCallback, useEffect, useRef, useState } from 'react'
import { describeError } from '../api/client.js'
import { describeCount } from './format.js'
import GenerateKeyForm from './GenerateKeyForm.jsx'
import KeyTable from './KeyTable.jsx'
import LatticeGlyph from './LatticeGlyph.jsx'

export const KEY_PAGE_SIZE = 25

export default function KeysPage({ api, onUnauthorized }) {
  const [keys, setKeys] = useState([])
  const [nextBefore, setNextBefore] = useState(null)
  const [status, setStatus] = useState('loading') // loading | ready | error
  const [loadError, setLoadError] = useState(null)
  const [loadingMore, setLoadingMore] = useState(false)
  const [moreError, setMoreError] = useState(null)
  const [freshId, setFreshId] = useState(null)
  // Only the newest list request may change the list, so a slow first page cannot undo a later one.
  const latest = useRef(0)

  const failed = useCallback(
    (error) => {
      if (error?.code === 'unauthorized' && onUnauthorized) {
        onUnauthorized()
        return true
      }
      return false
    },
    [onUnauthorized],
  )

  const load = useCallback(async () => {
    const request = ++latest.current
    setStatus('loading')
    setMoreError(null)
    try {
      const page = await api.listKeys({ limit: KEY_PAGE_SIZE })
      if (request !== latest.current) return
      setKeys(page.keyPairs)
      setNextBefore(page.nextBefore ?? null)
      setStatus('ready')
    } catch (error) {
      if (request !== latest.current || failed(error)) return
      setLoadError(describeError(error))
      setStatus('error')
    }
  }, [api, failed])

  useEffect(() => {
    load()
  }, [load])

  async function loadMore() {
    const request = ++latest.current
    setLoadingMore(true)
    setMoreError(null)
    try {
      const page = await api.listKeys({ limit: KEY_PAGE_SIZE, before: nextBefore })
      if (request !== latest.current) return
      // A key pair can already be on screen if it was added here (generated or a rotation's replacement).
      setKeys((current) => {
        const shown = new Set(current.map((key) => key.keyPairId))
        return [...current, ...page.keyPairs.filter((key) => !shown.has(key.keyPairId))]
      })
      setNextBefore(page.nextBefore ?? null)
    } catch (error) {
      if (request !== latest.current || failed(error)) return
      setMoreError(describeError(error))
    } finally {
      if (request === latest.current) setLoadingMore(false)
    }
  }

  /**
   * After a rotation or revocation: update those rows in place, so the pages already loaded and the open row stay.
   * A rotation's replacement and the old key pair's new state are put on screen together, so the list never shows
   * the replacement next to an old key pair that still reads as active.
   */
  async function changed({ id, replacement, updated }) {
    let old = updated
    let reload = false
    if (!old) {
      try {
        old = await api.getKey(id)
      } catch (error) {
        if (failed(error)) return
        reload = true
      }
    }
    setKeys((current) => {
      const rows = old ? current.map((k) => (k.keyPairId === old.keyPairId ? old : k)) : current
      return replacement ? [replacement, ...rows.filter((k) => k.keyPairId !== replacement.keyPairId)] : rows
    })
    if (replacement) setFreshId(replacement.keyPairId)
    if (reload) load()
  }

  return (
    <>
      <GenerateKeyForm
        api={api}
        onGenerated={(key) => {
          setKeys((current) => [key, ...current])
          setFreshId(key.keyPairId)
        }}
        onUnauthorized={onUnauthorized}
      />

      <section className="panel key-list" aria-labelledby="key-list-title">
        <div className="panel-head">
          <h2 id="key-list-title">Your key pairs</h2>
          {status === 'ready' && keys.length > 0 && (
            <p className="panel-meta">{describeCount(keys, nextBefore != null)}</p>
          )}
        </div>
        {status === 'loading' && (
          <p className="panel-note" role="status">
            Loading key pairs…
          </p>
        )}
        {status === 'error' && (
          <div className="problem panel-problem" role="alert">
            <p>{loadError}</p>
            <button type="button" className="button-secondary" onClick={() => load()}>
              Try again
            </button>
          </div>
        )}
        {status === 'ready' && keys.length === 0 && (
          <div className="empty">
            <LatticeGlyph id="00000000-0000-4000-8000-000000000000" tone="empty" size={64} />
            <p className="panel-note">No key pairs yet. Choose an algorithm and generate your first one.</p>
          </div>
        )}
        {status === 'ready' && keys.length > 0 && (
          <>
            <KeyTable keys={keys} freshId={freshId} api={api} onUnauthorized={onUnauthorized} onChanged={changed} />
            {nextBefore && (
              <div className="list-foot">
                <button type="button" className="button-secondary" disabled={loadingMore} onClick={loadMore}>
                  {loadingMore ? 'Loading…' : 'Load more'}
                </button>
              </div>
            )}
            {moreError && (
              <p className="problem panel-problem" role="alert">
                {moreError}
              </p>
            )}
          </>
        )}
      </section>
    </>
  )
}
