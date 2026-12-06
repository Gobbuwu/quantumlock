import { fireEvent, render } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { withViewTransition } from './components/motion.js'
import PointerEffects, { cipherFrame, DECRYPT_MS, FIRE_MS, IDLE_BOX, LOCK_PAD } from './components/PointerEffects.jsx'

/** matchMedia that answers each query from `answers`; jsdom has none of its own. */
function stubMedia(answers) {
  window.matchMedia = (query) => ({ matches: answers[query] ?? false })
}
const FINE = '(hover: hover) and (pointer: fine)'
const REDUCE = '(prefers-reduced-motion: reduce)'

afterEach(() => {
  delete window.matchMedia
  delete document.startViewTransition
  vi.useRealTimers()
  vi.restoreAllMocks()
  document.body.replaceChildren()
})

function button(className, label, box) {
  const element = document.createElement('button')
  element.className = className
  element.textContent = label
  element.getBoundingClientRect = () => box
  document.body.append(element)
  return element
}
const px = (element, name) => element.style.getPropertyValue(name)

describe('cipherFrame (KAN-51)', () => {
  it('keeps the label length and its spaces, and reveals the real characters from the left', () => {
    const frame = cipherFrame('Generate key pair', 0.5, () => 0)
    expect(frame).toHaveLength('Generate key pair'.length)
    expect(frame.slice(0, 8)).toBe('Generate')
    expect(frame[8]).toBe(' ')
    expect(frame[12]).toBe(' ')
    expect(frame.slice(9, 12)).not.toBe('key')
  })

  it('is the real label once done', () => {
    expect(cipherFrame('Revoke', 1)).toBe('Revoke')
  })
})

describe('Lock-on cursor (KAN-51)', () => {
  it('keeps the system cursor for touch and keyboard', () => {
    stubMedia({ [FINE]: false })
    const { container } = render(<PointerEffects />)
    expect(container.querySelector('.lock-cursor')).toBeNull()
    expect(document.documentElement).not.toHaveClass('has-lock-cursor')
  })

  it('keeps the system cursor when the person prefers less motion', () => {
    stubMedia({ [FINE]: true, [REDUCE]: true })
    const { container } = render(<PointerEffects />)
    expect(container.querySelector('.lock-cursor')).toBeNull()
  })

  it('hides the system cursor only while it is shown', () => {
    stubMedia({ [FINE]: true })
    const { unmount } = render(<PointerEffects />)
    expect(document.documentElement).toHaveClass('has-lock-cursor')
    unmount()
    expect(document.documentElement).not.toHaveClass('has-lock-cursor')
  })

  it('frames the pointer when idle and locks onto a control’s edges', () => {
    stubMedia({ [FINE]: true })
    const { container } = render(<PointerEffects />)
    const cursor = container.querySelector('.lock-cursor')

    fireEvent.pointerMove(document.body, { clientX: 50, clientY: 60 })
    expect(cursor).toHaveClass('is-on')
    expect(cursor).not.toHaveClass('is-locked')
    expect(px(cursor, '--l')).toBe(`${50 - IDLE_BOX / 2}px`)
    expect(px(cursor, '--w')).toBe(`${IDLE_BOX}px`)

    const target = button('button-link', 'Show details', { left: 100, top: 200, width: 120, height: 40 })
    fireEvent.pointerMove(target, { clientX: 130, clientY: 210 })
    expect(cursor).toHaveClass('is-locked')
    expect(px(cursor, '--l')).toBe(`${100 - LOCK_PAD}px`)
    expect(px(cursor, '--t')).toBe(`${200 - LOCK_PAD}px`)
    expect(px(cursor, '--w')).toBe(`${120 + LOCK_PAD * 2}px`)
    expect(px(cursor, '--h')).toBe(`${40 + LOCK_PAD * 2}px`)
  })

  it('takes a key row’s algorithm colour', () => {
    stubMedia({ [FINE]: true })
    const { container } = render(<PointerEffects />)
    const table = document.createElement('table')
    table.innerHTML = '<tbody><tr class="key-row"><td><svg class="glyph glyph-dsa"></svg></td></tr></tbody>'
    document.body.append(table)
    const row = table.querySelector('tr')
    row.getBoundingClientRect = () => ({ left: 0, top: 0, width: 600, height: 60 })

    fireEvent.pointerMove(row.querySelector('td'), { clientX: 10, clientY: 10 })
    const cursor = container.querySelector('.lock-cursor')
    expect(cursor).toHaveClass('is-locked', 'tone-dsa')
    expect(cursor).not.toHaveClass('tone-kem')
  })

  it('decrypts a button label on hover, then shows the real label again', () => {
    vi.useFakeTimers()
    let now = 0
    vi.spyOn(performance, 'now').mockImplementation(() => now)
    stubMedia({ [FINE]: true })
    render(<PointerEffects />)
    const target = button('button-primary', 'Generate key pair', { left: 0, top: 0, width: 200, height: 44 })

    fireEvent.pointerMove(target, { clientX: 20, clientY: 20 })
    expect(target).toHaveClass('is-decrypting')
    expect(target.getAttribute('data-cipher')).toHaveLength('Generate key pair'.length)
    // The real label stays in the button for screen readers and tests.
    expect(target).toHaveTextContent('Generate key pair')
    expect(target.getAttribute('style') ?? '').toBe('')

    now = DECRYPT_MS
    vi.advanceTimersByTime(50)
    expect(target).not.toHaveClass('is-decrypting')
    expect(target.hasAttribute('data-cipher')).toBe(false)
  })
})

describe('withViewTransition (KAN-50)', () => {
  it('updates at once where the browser has no view transitions', () => {
    const update = vi.fn()
    withViewTransition(update)
    expect(update).toHaveBeenCalledOnce()
  })

  it('updates at once, without a transition, when the person prefers less motion', () => {
    stubMedia({ [REDUCE]: true })
    document.startViewTransition = vi.fn()
    const update = vi.fn()
    withViewTransition(update)
    expect(update).toHaveBeenCalledOnce()
    expect(document.startViewTransition).not.toHaveBeenCalled()
  })

  it('runs the update inside a view transition otherwise', () => {
    stubMedia({})
    document.startViewTransition = vi.fn((callback) => callback())
    const update = vi.fn()
    withViewTransition(update)
    expect(document.startViewTransition).toHaveBeenCalledOnce()
    expect(update).toHaveBeenCalledOnce()
  })
})

describe('Lock-on click response (KAN-51)', () => {
  it('clamps on press and springs open on release, then settles', () => {
    vi.useFakeTimers()
    stubMedia({ [FINE]: true })
    const { container } = render(<PointerEffects />)
    const cursor = container.querySelector('.lock-cursor')

    fireEvent.pointerDown(document.body)
    expect(cursor).toHaveClass('is-pressed')
    fireEvent.pointerUp(document.body)
    expect(cursor).not.toHaveClass('is-pressed')
    expect(cursor).toHaveClass('is-fired')
    vi.advanceTimersByTime(FIRE_MS)
    expect(cursor).not.toHaveClass('is-fired')
  })
})
