/**
 * Audit log export as CSV (KAN-47), built in the browser from the audit log API.
 *
 * Every field is checked against the one shape the API gives it (a number, a UTC time, a fixed word or a key ID)
 * before it goes into the file. Nothing else can get in, so no cell can start a spreadsheet formula (CSV injection)
 * and no quoting is ever needed.
 */

export const AUDIT_ACTIONS = ['generate', 'encapsulate', 'decapsulate', 'sign', 'verify', 'rotate', 'revoke']

/** Rows per request (the API's most) and the most rows one export reads: 50 requests, under the rate limit. */
export const EXPORT_PAGE_SIZE = 100
export const MAX_EXPORT_ROWS = 5000

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/
const SHAPES = {
  id: (v) => typeof v === 'string' && /^[1-9][0-9]{0,17}$/.test(v),
  time: (v) => typeof v === 'string' && /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z$/.test(v),
  action: (v) => AUDIT_ACTIONS.includes(v),
  status: (v) => v === 'success' || v === 'failure',
  keyPairId: (v) => v === null || (typeof v === 'string' && UUID.test(v)),
  apiKeyId: (v) => v === null || (typeof v === 'string' && UUID.test(v)),
}
const COLUMNS = ['id', 'time', 'action', 'status', 'keyPairId', 'apiKeyId']
const HEADER = 'id,time,action,result,key_pair_id,api_key_id'

/** Thrown when the API sends a row that does not have the expected shape. Nothing is exported then. */
export class UnexpectedRowError extends Error {
  constructor() {
    super('unexpected_response')
    this.code = 'unexpected_response'
  }
}

/** The rows as RFC 4180 CSV: a header line, then one line per row, each ending in CRLF. */
export function toCsv(entries) {
  const lines = [HEADER]
  for (const entry of entries) {
    for (const column of COLUMNS) {
      if (!SHAPES[column](entry?.[column])) throw new UnexpectedRowError()
    }
    lines.push(COLUMNS.map((column) => entry[column] ?? '').join(','))
  }
  return lines.map((line) => line + '\r\n').join('')
}

/**
 * Reads every row that matches the filters, newest first, at most MAX_EXPORT_ROWS. onProgress(rowsSoFar) runs
 * after each page; isCancelled() is checked before each request. Returns { entries, truncated, cancelled }.
 */
export async function readAllRows(api, filters, { onProgress = () => {}, isCancelled = () => false, maxRows = MAX_EXPORT_ROWS } = {}) {
  const entries = []
  const seen = new Set()
  let before
  while (entries.length < maxRows) {
    if (isCancelled()) return { entries, truncated: false, cancelled: true }
    const page = await api.auditLog({ ...filters, before, limit: EXPORT_PAGE_SIZE })
    for (const entry of page.entries) {
      // A row seen twice means the API is not paging as it should: stop rather than loop.
      if (seen.has(entry?.id)) throw new UnexpectedRowError()
      seen.add(entry?.id)
      entries.push(entry)
    }
    onProgress(Math.min(entries.length, maxRows))
    if (!page.nextBefore) return { entries, truncated: false, cancelled: false }
    before = page.nextBefore
  }
  return { entries: entries.slice(0, maxRows), truncated: true, cancelled: false }
}

/** quantumlock-audit-2026-11-28.csv, with the filters in the name so two exports are told apart. */
export function exportFileName({ keyPairId, action, status } = {}, now = new Date()) {
  const day = [now.getFullYear(), now.getMonth() + 1, now.getDate()].map((n) => String(n).padStart(2, '0')).join('-')
  const parts = ['quantumlock-audit', day]
  if (keyPairId && UUID.test(keyPairId)) parts.push(keyPairId.slice(0, 8))
  if (action && AUDIT_ACTIONS.includes(action)) parts.push(action)
  if (status === 'success' || status === 'failure') parts.push(status)
  return parts.join('-') + '.csv'
}

/** Hands the text to the browser as a file download. The object URL is released once the download has started. */
export function downloadText(text, fileName, type = 'text/csv;charset=utf-8') {
  const url = URL.createObjectURL(new Blob([text], { type }))
  const link = document.createElement('a')
  link.href = url
  link.download = fileName
  link.hidden = true
  document.body.appendChild(link)
  link.click()
  link.remove()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
