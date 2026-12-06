import { flushSync } from 'react-dom'

/** True when the person asked the system for less motion. jsdom has no matchMedia, which counts as no preference. */
export function prefersReducedMotion() {
  return window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false
}

/** True for a mouse or trackpad that can hover. Touch screens and keyboards get no pointer effects. */
export function hasFinePointer() {
  return window.matchMedia?.('(hover: hover) and (pointer: fine)').matches ?? false
}

/**
 * Runs a React state update inside a view transition (KAN-50), so the page change animates with the CSS in
 * styles.css. Browsers without the View Transitions API, and people who prefer less motion, get the change at once.
 */
export function withViewTransition(update) {
  if (!document.startViewTransition || prefersReducedMotion()) {
    update()
    return
  }
  document.startViewTransition(() => flushSync(update))
}
