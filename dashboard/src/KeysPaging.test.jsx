import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import App from './App.jsx'
import { ApiError } from './api/client.js'
import { createMockApi } from './api/mock.js'

// 30 key pairs, one minute apart, newest last in this list. Ids start with their number, so each has its own short id.
const KEYS = Array.from({ length: 30 }, (_, i) => ({
  keyPairId: `${String(i).padStart(8, 'a')}-0000-4000-8000-000000000000`,
  algorithm: i % 2 ? 'ML-DSA-65' : 'ML-KEM-1024',
  status: 'active',
  publicKey: 'cHVibGljLWtleQ==',
  createdAt: new Date(Date.parse('2026-11-01T10:00:00Z') + i * 60_000).toISOString(),
}))
const keyRows = () => screen.getAllByRole('row').filter((row) => row.classList.contains('key-row'))

function setup() {
  window.location.hash = ''
  const api = createMockApi({ initialKeys: KEYS, delayMs: 0 })
  const user = userEvent.setup()
  render(<App api={api} />)
  return { api, user }
}

afterEach(() => {
  window.location.hash = ''
})

describe('pages of the key pair list', () => {
  it('shows 25 key pairs, then the rest with Load more', async () => {
    const { api, user } = setup()
    const list = vi.spyOn(api, 'listKeys')
    await screen.findByRole('table')
    expect(keyRows()).toHaveLength(25)
    expect(screen.getByText('25 key pairs shown, more exist')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Load more' }))
    await waitFor(() => expect(keyRows()).toHaveLength(30))
    expect(list).toHaveBeenLastCalledWith({ limit: 25, before: KEYS[5].keyPairId })
    expect(screen.queryByRole('button', { name: 'Load more' })).not.toBeInTheDocument()
    expect(screen.getByText('30 key pairs, 30 active')).toBeInTheDocument()
    // Newest first, all of them once.
    const ids = keyRows().map((row) => row.querySelector('code.key-id').title)
    expect(ids).toEqual([...KEYS].reverse().map((key) => key.keyPairId))
  })

  it('rotating a key pair on page two updates the rows in place and keeps it open', async () => {
    const { api, user } = setup()
    await screen.findByRole('table')
    await user.click(screen.getByRole('button', { name: 'Load more' }))
    await waitFor(() => expect(keyRows()).toHaveLength(30))
    const list = vi.spyOn(api, 'listKeys')
    // The old key pair's new state arrives late: the replacement must not be shown before it.
    const getKey = api.getKey.bind(api)
    vi.spyOn(api, 'getKey').mockImplementation(async (id) => {
      await new Promise((resolve) => setTimeout(resolve, 50))
      return getKey(id)
    })

    const oldest = KEYS[0].keyPairId
    await user.click(screen.getByRole('button', { name: `Show details of ${oldest.slice(0, 8)}` }))
    const actions = screen.getByRole('group', { name: `Actions for ${oldest.slice(0, 8)}` })
    await user.click(within(actions).getByRole('button', { name: 'Rotate' }))
    await user.click(screen.getByRole('button', { name: 'Rotate key pair' }))

    await waitFor(() => expect(keyRows()).toHaveLength(31))
    expect(within(keyRows()[0]).getByText('Active')).toBeInTheDocument() // the replacement, on top
    expect(within(keyRows()[30]).getByText('Rotated')).toBeInTheDocument() // the old one, still on page two
    expect(screen.getByRole('group', { name: `Actions for ${oldest.slice(0, 8)}` })).toBeInTheDocument()
    expect(list).not.toHaveBeenCalled() // no reload of page one

    await user.click(within(actions).getByRole('button', { name: 'Revoke' }))
    await user.click(screen.getByRole('button', { name: 'Revoke for good' }))
    await waitFor(() => expect(within(keyRows()[30]).getByText('Revoked')).toBeInTheDocument())
    expect(keyRows()).toHaveLength(31)
  })

  it('a key pair generated before Load more is not shown twice', async () => {
    const { user } = setup()
    await screen.findByRole('table')
    await user.click(screen.getByRole('button', { name: 'Generate key pair' }))
    await waitFor(() => expect(keyRows()).toHaveLength(26))
    await user.click(screen.getByRole('button', { name: 'Load more' }))
    await waitFor(() => expect(keyRows()).toHaveLength(31))
    const ids = keyRows().map((row) => row.querySelector('code.key-id').title)
    expect(new Set(ids).size).toBe(31)
  })

  it('a failed Load more keeps the rows and says why', async () => {
    const { api, user } = setup()
    await screen.findByRole('table')
    api.listKeys = vi.fn().mockRejectedValue(new ApiError(429, 'rate_limited', 12))
    await user.click(screen.getByRole('button', { name: 'Load more' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Try again in 12 seconds')
    expect(keyRows()).toHaveLength(25)
    expect(screen.getByRole('button', { name: 'Load more' })).toBeEnabled()
  })

  it('a refused API key during Load more asks for a new key', async () => {
    window.location.hash = ''
    const api = createMockApi({ initialKeys: KEYS, delayMs: 0 })
    const keyStore = { value: 'ql_test_x', get() { return this.value }, set(v) { this.value = v }, clear() { this.value = null } }
    const user = userEvent.setup()
    render(<App api={api} keyStore={keyStore} />)
    await screen.findByRole('table')
    api.listKeys = vi.fn().mockRejectedValue(new ApiError(401, 'unauthorized'))
    await user.click(screen.getByRole('button', { name: 'Load more' }))
    expect(await screen.findByRole('heading', { name: 'Enter your API key' })).toBeInTheDocument()
  })
})
