import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import App from './App.jsx'
import { ApiError } from './api/client.js'
import { createMockApi } from './api/mock.js'

const KEM = {
  keyPairId: '7a2f91c4-0000-4000-8000-000000000002',
  algorithm: 'ML-KEM-1024',
  status: 'active',
  publicKey: 'a2VtLXB1YmxpYy1rZXk=',
  createdAt: '2026-11-21T15:04:00Z',
}
const DSA = { ...KEM, keyPairId: '5d1e0f22-0000-4000-8000-000000000001', algorithm: 'ML-DSA-65' }
const base64Of = (size, fill = 7) => btoa(String.fromCharCode(...new Uint8Array(size).fill(fill)))

function setup(keys) {
  window.location.hash = ''
  const api = createMockApi({ initialKeys: keys, delayMs: 0 })
  const user = userEvent.setup()
  render(<App api={api} />)
  return { api, user }
}

async function openDetails(user, id) {
  await screen.findByRole('table')
  await user.click(screen.getByRole('button', { name: `Show details of ${id.slice(0, 8)}` }))
  return screen.getByRole('group', { name: `Actions for ${id.slice(0, 8)}` })
}

afterEach(() => {
  window.location.hash = ''
})

describe('encapsulate and decapsulate (ML-KEM-1024)', () => {
  it('encapsulates, then decapsulating the same ciphertext gives the same secret', async () => {
    const { api, user } = setup([KEM])
    const encapsulate = vi.spyOn(api, 'encapsulate')
    const decapsulate = vi.spyOn(api, 'decapsulate')
    const actions = await openDetails(user, KEM.keyPairId)

    await user.click(within(actions).getByRole('button', { name: 'Encapsulate' }))
    const encForm = screen.getByRole('form', { name: 'Encapsulate a shared secret' })
    await user.click(within(encForm).getByRole('button', { name: 'Make a shared secret' }))
    expect(encapsulate).toHaveBeenCalledWith(KEM.keyPairId)
    const ciphertext = (await within(encForm).findByRole('textbox', { name: 'Ciphertext' })).value
    expect(atob(ciphertext)).toHaveLength(1568)
    const { sharedSecret } = await encapsulate.mock.results[0].value

    // Hidden until asked for, and not in the page at all while hidden.
    expect(within(encForm).getByLabelText('Shared secret hidden')).toBeInTheDocument()
    expect(document.body.textContent).not.toContain(sharedSecret)
    await user.click(within(encForm).getByRole('button', { name: 'Show secret' }))
    expect(within(encForm).getByText(sharedSecret)).toBeInTheDocument()
    expect(within(encForm).queryByRole('button', { name: /Copy secret/ })).not.toBeInTheDocument()

    await user.click(within(actions).getByRole('button', { name: 'Decapsulate' }))
    const decForm = screen.getByRole('form', { name: 'Decapsulate a ciphertext' })
    await user.click(within(decForm).getByRole('button', { name: 'Use the last ciphertext' }))
    expect(within(decForm).getByLabelText('Ciphertext')).toHaveValue(ciphertext)
    await user.click(within(decForm).getByRole('button', { name: 'Get the shared secret' }))
    expect(decapsulate).toHaveBeenCalledWith(KEM.keyPairId, ciphertext)
    expect(await within(decForm).findByText(/^Same secret as Encapsulate made\./)).toBeInTheDocument()
    expect(within(decForm).getByLabelText('Shared secret hidden')).toBeInTheDocument()
    await user.click(within(decForm).getByRole('button', { name: 'Show secret' }))
    expect(within(decForm).getByText(sharedSecret)).toBeInTheDocument()
  })

  it('a changed ciphertext gives a different secret, shown as not the same, never as an error', async () => {
    const { user } = setup([KEM])
    const actions = await openDetails(user, KEM.keyPairId)
    await user.click(within(actions).getByRole('button', { name: 'Encapsulate' }))
    await user.click(screen.getByRole('button', { name: 'Make a shared secret' }))
    const ciphertext = (await screen.findByRole('textbox', { name: 'Ciphertext' })).value

    await user.click(within(actions).getByRole('button', { name: 'Decapsulate' }))
    const decForm = screen.getByRole('form', { name: 'Decapsulate a ciphertext' })
    const changed = (ciphertext[0] === 'A' ? 'B' : 'A') + ciphertext.slice(1)
    await user.click(within(decForm).getByLabelText('Ciphertext'))
    await user.paste(changed)
    await user.click(within(decForm).getByRole('button', { name: 'Get the shared secret' }))
    expect(await within(decForm).findByText(/^Not the same secret as Encapsulate made\./)).toBeInTheDocument()
    expect(within(decForm).queryByRole('alert')).not.toBeInTheDocument()
  })

  it('a new result starts hidden again', async () => {
    const { user } = setup([KEM])
    const actions = await openDetails(user, KEM.keyPairId)
    await user.click(within(actions).getByRole('button', { name: 'Encapsulate' }))
    const encForm = screen.getByRole('form', { name: 'Encapsulate a shared secret' })
    await user.click(within(encForm).getByRole('button', { name: 'Make a shared secret' }))
    await user.click(await within(encForm).findByRole('button', { name: 'Show secret' }))
    expect(within(encForm).getByRole('button', { name: 'Hide secret' })).toBeInTheDocument()
    await user.click(within(encForm).getByRole('button', { name: 'Make a shared secret' }))
    expect(await within(encForm).findByLabelText('Shared secret hidden')).toBeInTheDocument()
  })

  it.each([
    ['not Base64', 'not base64!', 'Paste the ciphertext as Base64'],
    ['too short', base64Of(1567), 'is 1567 bytes'],
    ['too long', base64Of(1569), 'is 1569 bytes'],
    ['empty', '', 'Paste the ciphertext as Base64'],
  ])('refuses a ciphertext that is %s without calling the API', async (_name, text, message) => {
    const { api, user } = setup([KEM])
    const decapsulate = vi.spyOn(api, 'decapsulate')
    const actions = await openDetails(user, KEM.keyPairId)
    await user.click(within(actions).getByRole('button', { name: 'Decapsulate' }))
    const decForm = screen.getByRole('form', { name: 'Decapsulate a ciphertext' })
    if (text) {
      await user.click(within(decForm).getByLabelText('Ciphertext'))
      await user.paste(text)
    }
    await user.click(within(decForm).getByRole('button', { name: 'Get the shared secret' }))
    expect(within(decForm).getByRole('alert')).toHaveTextContent(message)
    expect(decapsulate).not.toHaveBeenCalled()
  })

  it('accepts a pasted ciphertext with line breaks, and offers no comparison without an encapsulation', async () => {
    const { api, user } = setup([KEM])
    const decapsulate = vi.spyOn(api, 'decapsulate')
    const actions = await openDetails(user, KEM.keyPairId)
    await user.click(within(actions).getByRole('button', { name: 'Decapsulate' }))
    const decForm = screen.getByRole('form', { name: 'Decapsulate a ciphertext' })
    expect(within(decForm).queryByRole('button', { name: 'Use the last ciphertext' })).not.toBeInTheDocument()
    const ciphertext = base64Of(1568)
    await user.click(within(decForm).getByLabelText('Ciphertext'))
    await user.paste(`${ciphertext.slice(0, 76)}\n${ciphertext.slice(76)}\n`)
    await user.click(within(decForm).getByRole('button', { name: 'Get the shared secret' }))
    expect(decapsulate).toHaveBeenCalledWith(KEM.keyPairId, ciphertext)
    expect(await within(decForm).findByLabelText('Shared secret hidden')).toBeInTheDocument()
    expect(within(decForm).queryByText(/Encapsulate made/)).not.toBeInTheDocument()
  })

  it('does not show an answer of the wrong size', async () => {
    const { api, user } = setup([KEM])
    api.encapsulate = vi.fn().mockResolvedValue({ keyPairId: KEM.keyPairId, ciphertext: base64Of(1568), sharedSecret: base64Of(16) })
    const actions = await openDetails(user, KEM.keyPairId)
    await user.click(within(actions).getByRole('button', { name: 'Encapsulate' }))
    await user.click(screen.getByRole('button', { name: 'Make a shared secret' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('wrong size')
    expect(screen.queryByRole('textbox', { name: 'Ciphertext' })).not.toBeInTheDocument()
  })

  it('a rotated key pair in its grace period can only decapsulate', async () => {
    const rotated = { ...KEM, status: 'rotated', gracePeriodEndsAt: new Date(Date.now() + 86_400_000).toISOString() }
    const { user } = setup([rotated])
    const actions = await openDetails(user, KEM.keyPairId)
    const names = within(actions).getAllByRole('button').map((b) => b.textContent)
    expect(names).toEqual(['Decapsulate', 'Revoke'])
  })

  it('an ML-DSA-65 key pair offers no key exchange', async () => {
    const { user } = setup([DSA])
    const actions = await openDetails(user, DSA.keyPairId)
    expect(within(actions).queryByRole('button', { name: 'Encapsulate' })).not.toBeInTheDocument()
    expect(within(actions).queryByRole('button', { name: 'Decapsulate' })).not.toBeInTheDocument()
  })

  it('explains an API refusal', async () => {
    const { api, user } = setup([KEM])
    api.encapsulate = vi.fn().mockRejectedValue(new ApiError(400, 'key_not_active'))
    const actions = await openDetails(user, KEM.keyPairId)
    await user.click(within(actions).getByRole('button', { name: 'Encapsulate' }))
    await user.click(screen.getByRole('button', { name: 'Make a shared secret' }))
    expect(await screen.findByRole('alert')).toHaveTextContent(/verify or decapsulate until its grace period ends/)
  })

  it('keeps no ciphertext or secret in browser storage or the address', async () => {
    localStorage.clear()
    sessionStorage.clear()
    const { api, user } = setup([KEM])
    const encapsulate = vi.spyOn(api, 'encapsulate')
    const actions = await openDetails(user, KEM.keyPairId)
    await user.click(within(actions).getByRole('button', { name: 'Encapsulate' }))
    await user.click(screen.getByRole('button', { name: 'Make a shared secret' }))
    await screen.findByRole('textbox', { name: 'Ciphertext' })
    const { sharedSecret } = await encapsulate.mock.results[0].value
    expect(localStorage.length + sessionStorage.length).toBe(0)
    expect(window.location.href).not.toContain(encodeURIComponent(sharedSecret))
    expect(window.location.href).not.toContain(sharedSecret)

    // Closing the details forgets it.
    await user.click(screen.getByRole('button', { name: `Hide details of ${KEM.keyPairId.slice(0, 8)}` }))
    await user.click(screen.getByRole('button', { name: `Show details of ${KEM.keyPairId.slice(0, 8)}` }))
    await user.click(screen.getByRole('button', { name: 'Decapsulate' }))
    expect(screen.queryByRole('button', { name: 'Use the last ciphertext' })).not.toBeInTheDocument()
  })
})
