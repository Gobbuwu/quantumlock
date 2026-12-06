import { fireEvent, render } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { withViewTransition } from './components/motion.js'
import PointerEffects, { MAGNET_PX } from './components/PointerEffects.jsx'

/** matchMedia that answers each query from `answers`; jsdom has none of its own. */
function stubMedia(answers) {
  window.matchMedia = (query) => ({ matches: answers[query] ?? false })
}
const FINE = '(hover: hover) and (pointer: fine)'
const REDUCE = '(prefers-reduced-motion: reduce)'

afterEach(() => {
  delete window.matchMedia
  delete document.startViewTransition
})

function primaryButton() {
  const button = document.createElement('button')
  button.className = 'button-primary'
  button.textContent = 'Generate key pair'
  button.getBoundingClientRect = () => ({ left: 100, top: 100, width: 200, height: 40 })
  document.body.append(button)
  return button
}

describe('Pointer effects (KAN-50)', () => {
  it('draws no cursor ring for touch or keyboard', () => {
    stubMedia({ [FINE]: false })
    const { container } = render(<PointerEffects />)
    expect(container.querySelector('.cursor-ring')).toBeNull()
  })

  it('draws no cursor ring when the person prefers less motion', () => {
    stubMedia({ [FINE]: true, [REDUCE]: true })
    const { container } = render(<PointerEffects />)
    expect(container.querySelector('.cursor-ring')).toBeNull()
  })

  it('moves the ring with the mouse and leans a primary button toward it, within its limit', () => {
    stubMedia({ [FINE]: true })
    const { container } = render(<PointerEffects />)
    const ring = container.querySelector('.cursor-ring')
    const button = primaryButton()

    // The right edge, vertically centred: the full lean to the right, none up or down.
    fireEvent.pointerMove(button, { clientX: 300, clientY: 120 })
    expect(ring.style.getPropertyValue('--x')).toBe('300px')
    expect(ring).toHaveClass('is-on', 'is-active')
    expect(button.style.getPropertyValue('--mx')).toBe(`${MAGNET_PX.toFixed(1)}px`)
    expect(button.style.getPropertyValue('--my')).toBe('0.0px')
    // No inline style attribute text beyond the custom properties (CSP style-src 'self').
    expect(button.getAttribute('style')).not.toMatch(/transform/)

    // Leaving the button lets it spring back.
    fireEvent.pointerMove(document.body, { clientX: 10, clientY: 10 })
    expect(button.style.getPropertyValue('--mx')).toBe('')
    expect(ring).not.toHaveClass('is-active')
    button.remove()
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
