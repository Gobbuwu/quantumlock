import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import App from './App.jsx'
import { ApiError } from './api/client.js'
import { createMockApi } from './api/mock.js'
import { exportFileName, readAllRows, toCsv, UnexpectedRowError } from './components/auditCsv.js'

const KP = '5d1e0f22-0000-4000-8000-000000000001'
const AK = '4c1d2e3f-0000-4000-8000-00000000a11e'
const row = (id, over = {}) => ({
  id: String(id),
  time: '2026-11-23T01:04:05.123456Z',
  action: 'sign',
  status: 'success',
  keyPairId: KP,
  apiKeyId: AK,
  ...over,
})

/** A fake audit log API with n rows, ids n down to 1, paging like the real one. */
function pagingApi(n) {
  const all = Array.from({ length: n }, (_, i) => row(n - i))
  return {
    auditLog: vi.fn(async ({ before, limit }) => {
      const start = before ? all.findIndex((r) => r.id === before) + 1 : 0
      const entries = all.slice(start, start + limit)
      return { entries, nextBefore: start + limit < n ? entries[entries.length - 1].id : null }
    }),
  }
}

describe('building the CSV', () => {
  it('writes a header and one CRLF line per row, with empty cells for missing ids', () => {
    const csv = toCsv([row(12), row(9, { action: 'encapsulate', status: 'failure', keyPairId: null, apiKeyId: null })])
    expect(csv).toBe(
      'id,time,action,result,key_pair_id,api_key_id\r\n' +
        `12,2026-11-23T01:04:05.123456Z,sign,success,${KP},${AK}\r\n` +
        '9,2026-11-23T01:04:05.123456Z,encapsulate,failure,,\r\n',
    )
    expect(toCsv([])).toBe('id,time,action,result,key_pair_id,api_key_id\r\n')
  })

  it.each([
    ['a formula as the action', { action: '=HYPERLINK("http://x")' }],
    ['a formula as a key pair id', { keyPairId: '=1+1' }],
    ['a comma in the id', { id: '1,2' }],
    ['a time that is not UTC ISO 8601', { time: '2026-11-23 01:04' }],
    ['a line break in the time', { time: '2026-11-23T01:04:05Z\r\n=1' }],
    ['an unknown result', { status: 'ok' }],
    ['an upper-case key pair id', { keyPairId: KP.toUpperCase() }],
    ['a missing field', { apiKeyId: undefined }],
    ['a number as the id', { id: 12 }],
  ])('refuses a row with %s, so nothing unexpected reaches a spreadsheet', (_name, change) => {
    expect(() => toCsv([row(1, change)])).toThrow(UnexpectedRowError)
  })

  it('names the file after the day and the filters', () => {
    const day = new Date(2026, 10, 28, 15, 0)
    expect(exportFileName({}, day)).toBe('quantumlock-audit-2026-11-28.csv')
    expect(exportFileName({ keyPairId: KP, action: 'sign', status: 'failure' }, day)).toBe(
      'quantumlock-audit-2026-11-28-5d1e0f22-sign-failure.csv',
    )
    expect(exportFileName({ keyPairId: '../x', action: 'evil' }, day)).toBe('quantumlock-audit-2026-11-28.csv')
  })
})

describe('reading every page', () => {
  it('reads 100 rows a request until the last page, newest first', async () => {
    const api = pagingApi(250)
    const progress = []
    const read = await readAllRows(api, { action: 'sign' }, { onProgress: (n) => progress.push(n) })
    expect(read.entries.map((r) => Number(r.id))).toEqual(Array.from({ length: 250 }, (_, i) => 250 - i))
    expect(read.truncated).toBe(false)
    expect(api.auditLog.mock.calls.map(([q]) => q)).toEqual([
      { action: 'sign', before: undefined, limit: 100 },
      { action: 'sign', before: '151', limit: 100 },
      { action: 'sign', before: '51', limit: 100 },
    ])
    expect(progress).toEqual([100, 200, 250])
  })

  it('stops at the cap and says the file is cut short', async () => {
    const api = pagingApi(450)
    const read = await readAllRows(api, {}, { maxRows: 300 })
    expect(read.entries).toHaveLength(300)
    expect(read.truncated).toBe(true)
    expect(api.auditLog).toHaveBeenCalledTimes(3)
  })

  it('a log of exactly the cap is not cut short', async () => {
    const read = await readAllRows(pagingApi(300), {}, { maxRows: 300 })
    expect(read).toMatchObject({ truncated: false, cancelled: false })
    expect(read.entries).toHaveLength(300)
  })

  it('stops when cancelled, before the next request', async () => {
    const api = pagingApi(250)
    let cancelled = false
    const read = await readAllRows(api, {}, { onProgress: () => (cancelled = true), isCancelled: () => cancelled })
    expect(read.cancelled).toBe(true)
    expect(api.auditLog).toHaveBeenCalledTimes(1)
  })

  it('refuses an API that sends a row twice instead of paging on forever', async () => {
    const api = { auditLog: vi.fn().mockResolvedValue({ entries: [row(5)], nextBefore: '5' }) }
    await expect(readAllRows(api, {})).rejects.toThrow(UnexpectedRowError)
    expect(api.auditLog).toHaveBeenCalledTimes(2)
  })
})

describe('Export CSV on the audit screen', () => {
  let downloads
  beforeEach(() => {
    downloads = []
    let n = 0
    vi.spyOn(URL, 'createObjectURL').mockImplementation((blob) => {
      downloads.push({ blob })
      return `blob:export-${++n}`
    })
    vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => {})
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function click() {
      downloads[downloads.length - 1].name = this.download
      downloads[downloads.length - 1].href = this.href
    })
  })
  afterEach(() => {
    vi.restoreAllMocks()
    window.location.hash = ''
  })

  function show(api) {
    window.location.hash = '#audit'
    const user = userEvent.setup()
    render(<App api={api} />)
    return user
  }

  const KEY = { keyPairId: KP, algorithm: 'ML-DSA-65', status: 'active', publicKey: 'cHVibGlj', createdAt: '2026-11-21T15:04:00Z' }

  it('downloads the rows that match the filters as a CSV file', async () => {
    const api = createMockApi({ initialKeys: [KEY], delayMs: 0 })
    await api.sign(KP, 'aGk=')
    await api.verify(KP, 'aGk=', 'AAAA')
    const user = show(api)
    await screen.findByRole('table')
    await user.selectOptions(screen.getByLabelText('Action'), 'sign')
    await waitFor(() => expect(screen.getAllByRole('row')).toHaveLength(2))

    await user.click(screen.getByRole('button', { name: 'Export CSV' }))
    expect(await screen.findByText(/^Exported 1 entry to quantumlock-audit-\d{4}-\d{2}-\d{2}-sign\.csv\.$/)).toBeInTheDocument()
    expect(downloads).toHaveLength(1)
    expect(downloads[0].name).toMatch(/^quantumlock-audit-\d{4}-\d{2}-\d{2}-sign\.csv$/)
    expect(downloads[0].blob.type).toBe('text/csv;charset=utf-8')
    const text = await downloads[0].blob.text()
    const lines = text.split('\r\n')
    expect(lines[0]).toBe('id,time,action,result,key_pair_id,api_key_id')
    expect(lines[1]).toMatch(new RegExp(`^\\d+,[^,]+,sign,success,${KP},`))
    expect(lines).toHaveLength(3) // header, one row, and the empty string after the last CRLF
  })

  it('a failure part way downloads nothing and says why', async () => {
    const api = createMockApi({ initialKeys: [KEY], delayMs: 0 })
    const user = show(api)
    await screen.findByRole('table')
    api.auditLog = vi.fn().mockRejectedValue(new ApiError(429, 'rate_limited', 30))
    await user.click(screen.getByRole('button', { name: 'Export CSV' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Nothing was exported. Too many requests')
    expect(downloads).toHaveLength(0)
    expect(screen.getByRole('button', { name: 'Export CSV' })).toBeEnabled()
  })

  it('can be cancelled while it runs', async () => {
    const api = createMockApi({ initialKeys: [KEY], delayMs: 0 })
    const user = show(api)
    await screen.findByRole('table')
    let release
    api.auditLog = vi.fn(
      () => new Promise((resolve) => (release = () => resolve({ entries: [row(3)], nextBefore: '3' }))),
    )
    await user.click(screen.getByRole('button', { name: 'Export CSV' }))
    expect(screen.getByRole('status', { name: '' })).toBeDefined()
    expect(screen.getByText(/Exporting, 0 entries so far/)).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Cancel export' }))
    release()
    expect(await screen.findByText('Export cancelled. Nothing was downloaded.')).toBeInTheDocument()
    expect(api.auditLog).toHaveBeenCalledTimes(1)
    expect(downloads).toHaveLength(0)
  })

  it('a refused API key during the export asks for a new key', async () => {
    window.location.hash = '#audit'
    const api = createMockApi({ initialKeys: [KEY], delayMs: 0 })
    const keyStore = { value: 'ql_test_x', get() { return this.value }, set(v) { this.value = v }, clear() { this.value = null } }
    const user = userEvent.setup()
    render(<App api={api} keyStore={keyStore} />)
    await screen.findByRole('table')
    api.auditLog = vi.fn().mockRejectedValue(new ApiError(401, 'unauthorized'))
    await user.click(screen.getByRole('button', { name: 'Export CSV' }))
    expect(await screen.findByRole('heading', { name: 'Enter your API key' })).toBeInTheDocument()
    expect(downloads).toHaveLength(0)
  })

  it('there is nothing to export while no entries are shown', async () => {
    const api = createMockApi({ initialKeys: [], delayMs: 0 })
    show(api)
    expect(await screen.findByText('No entries yet.')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Export CSV' })).toBeDisabled()
  })
})
