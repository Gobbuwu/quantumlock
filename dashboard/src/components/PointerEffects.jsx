import { useEffect, useRef } from 'react'
import { hasFinePointer, prefersReducedMotion } from './motion.js'

// Controls the brackets lock onto. Key rows count too, so a key can be "locked" before it is opened.
const TARGET = 'button:not(:disabled), a[href], .algorithm-option, select, tr.key-row'
const TEXT = 'input, textarea'
// Buttons whose label decrypts on hover.
const CIPHER_TARGET = '.button-primary:not(:disabled), .button-secondary:not(:disabled)'
// Characters a label passes through while it decrypts.
const CIPHER = 'ABCDEFGHJKLMNPQRSTUVWXYZ0123456789#%&*+=<>/'
export const DECRYPT_MS = 360
// Space between a control's edge and the locked brackets, in pixels.
export const LOCK_PAD = 6
// Side of the idle reticle, in pixels.
export const IDLE_BOX = 22
// How long the brackets spring open after a click, in milliseconds.
export const FIRE_MS = 200

/**
 * One frame of a label decrypting: the first `progress` share of the characters are real, the rest are cipher
 * characters picked by `random`. Spaces stay spaces, so the word shapes show through.
 */
export function cipherFrame(label, progress, random = Math.random) {
  const real = Math.floor(label.length * progress)
  return Array.from(label, (char, i) =>
    i < real || char === ' ' ? char : CIPHER[Math.floor(random() * CIPHER.length)],
  ).join('')
}

/**
 * The lock-on cursor and decrypting button labels (KAN-51). Mouse and trackpad only: touch, keyboard and reduced
 * motion get the system cursor and plain buttons. The system cursor is hidden by a class on <html>, except over text
 * fields. Positions go through CSS custom properties set with style.setProperty (CSSOM) and the cipher text through a
 * data attribute shown by CSS, so the content security policy needs no change and screen readers keep the real label.
 */
export default function PointerEffects() {
  const reticle = useRef(null)
  const enabled = useRef(null)
  if (enabled.current === null) enabled.current = hasFinePointer() && !prefersReducedMotion()

  useEffect(() => {
    const cursor = reticle.current
    if (!cursor) return undefined
    const root = document.documentElement
    root.classList.add('has-lock-cursor')
    let locked = null
    let decrypting = null
    let timer = null
    let fired = null

    const set = (name, px) => cursor.style.setProperty(name, `${Math.round(px)}px`)
    function frame(left, top, width, height) {
      set('--l', left)
      set('--t', top)
      set('--w', width)
      set('--h', height)
    }

    function stopDecrypt() {
      clearInterval(timer)
      timer = null
      decrypting?.removeAttribute('data-cipher')
      decrypting?.classList.remove('is-decrypting')
      decrypting = null
    }

    function decrypt(button) {
      stopDecrypt()
      const label = button.textContent.trim()
      if (!label) return
      decrypting = button
      const started = performance.now()
      button.classList.add('is-decrypting')
      const tick = () => {
        const progress = Math.min(1, (performance.now() - started) / DECRYPT_MS)
        if (progress >= 1) return stopDecrypt()
        button.setAttribute('data-cipher', cipherFrame(label, progress))
      }
      tick()
      timer = setInterval(tick, 40)
    }

    function move(event) {
      set('--x', event.clientX)
      set('--y', event.clientY)
      cursor.classList.add('is-on')

      const target = event.target instanceof Element ? event.target : null
      cursor.classList.toggle('is-text', Boolean(target?.closest(TEXT)))
      const lock = target?.closest(TARGET) ?? null
      if (lock) {
        const box = lock.getBoundingClientRect()
        frame(box.left - LOCK_PAD, box.top - LOCK_PAD, box.width + LOCK_PAD * 2, box.height + LOCK_PAD * 2)
      } else {
        frame(event.clientX - IDLE_BOX / 2, event.clientY - IDLE_BOX / 2, IDLE_BOX, IDLE_BOX)
      }
      cursor.classList.toggle('is-locked', Boolean(lock))

      const row = lock?.matches('tr') ? lock : null
      cursor.classList.toggle('tone-kem', Boolean(row?.querySelector('.glyph-kem')))
      cursor.classList.toggle('tone-dsa', Boolean(row?.querySelector('.glyph-dsa')))

      if (lock !== locked) {
        locked = lock
        if (lock?.matches(CIPHER_TARGET)) decrypt(lock)
        else stopDecrypt()
      }
    }

    // Press: the brackets clamp shut on what is under them. Release: they spring open for a moment, then settle.
    const press = () => {
      cursor.classList.remove('is-fired')
      cursor.classList.add('is-pressed')
      stopDecrypt()
    }
    const release = () => {
      if (!cursor.classList.contains('is-pressed')) return
      cursor.classList.replace('is-pressed', 'is-fired')
      clearTimeout(fired)
      fired = setTimeout(() => cursor.classList.remove('is-fired'), FIRE_MS)
    }
    const leave = () => {
      cursor.classList.remove('is-on', 'is-locked')
      locked = null
      stopDecrypt()
    }

    document.addEventListener('pointermove', move, { passive: true })
    document.addEventListener('pointerdown', press)
    document.addEventListener('pointerup', release)
    root.addEventListener('pointerleave', leave)
    return () => {
      document.removeEventListener('pointermove', move)
      document.removeEventListener('pointerdown', press)
      document.removeEventListener('pointerup', release)
      root.removeEventListener('pointerleave', leave)
      root.classList.remove('has-lock-cursor')
      clearTimeout(fired)
      stopDecrypt()
    }
  }, [])

  if (!enabled.current) return null
  return (
    <div ref={reticle} className="lock-cursor" aria-hidden="true">
      <span className="lock-corner lock-tl" />
      <span className="lock-corner lock-tr" />
      <span className="lock-corner lock-bl" />
      <span className="lock-corner lock-br" />
      <span className="lock-dot" />
    </div>
  )
}
