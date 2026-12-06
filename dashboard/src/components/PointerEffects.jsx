import { useEffect, useRef } from 'react'
import { hasFinePointer, prefersReducedMotion } from './motion.js'

// How far a primary button leans toward the pointer, in pixels, at its edge.
export const MAGNET_PX = 6

const ACTIVE = 'button:not(:disabled), a[href], .algorithm-option, select'
const TEXT = 'input, textarea'

/**
 * The lattice cursor ring and the magnetic primary buttons (KAN-50). Mouse and trackpad only: touch, keyboard and
 * reduced motion get nothing, and the system cursor always stays. Positions go through CSS custom properties set with
 * style.setProperty (CSSOM), which the content security policy allows; no inline style attribute is written.
 */
export default function PointerEffects() {
  const ring = useRef(null)
  const enabled = useRef(false)
  if (!enabled.current) enabled.current = hasFinePointer() && !prefersReducedMotion()

  useEffect(() => {
    const cursor = ring.current
    if (!cursor) return undefined
    let magnet = null

    const release = () => {
      magnet?.style.removeProperty('--mx')
      magnet?.style.removeProperty('--my')
      magnet = null
    }

    function move(event) {
      cursor.style.setProperty('--x', `${event.clientX}px`)
      cursor.style.setProperty('--y', `${event.clientY}px`)
      cursor.classList.add('is-on')

      const target = event.target instanceof Element ? event.target : null
      cursor.classList.toggle('is-active', Boolean(target?.closest(ACTIVE)))
      cursor.classList.toggle('is-text', Boolean(target?.closest(TEXT)))
      const row = target?.closest('tr')
      const tone = row?.querySelector('.glyph-kem') ? 'kem' : row?.querySelector('.glyph-dsa') ? 'dsa' : null
      cursor.classList.toggle('tone-kem', tone === 'kem')
      cursor.classList.toggle('tone-dsa', tone === 'dsa')

      const button = target?.closest('.button-primary:not(:disabled)')
      if (button !== magnet) release()
      if (button) {
        const box = button.getBoundingClientRect()
        const dx = (event.clientX - (box.left + box.width / 2)) / (box.width / 2)
        const dy = (event.clientY - (box.top + box.height / 2)) / (box.height / 2)
        button.style.setProperty('--mx', `${(dx * MAGNET_PX).toFixed(1)}px`)
        button.style.setProperty('--my', `${(dy * MAGNET_PX).toFixed(1)}px`)
        magnet = button
      }
    }

    const leave = () => {
      cursor.classList.remove('is-on')
      release()
    }

    document.addEventListener('pointermove', move, { passive: true })
    document.documentElement.addEventListener('pointerleave', leave)
    return () => {
      document.removeEventListener('pointermove', move)
      document.documentElement.removeEventListener('pointerleave', leave)
      release()
    }
  }, [])

  return enabled.current ? <div ref={ring} className="cursor-ring" aria-hidden="true" /> : null
}
