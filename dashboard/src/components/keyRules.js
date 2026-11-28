/**
 * What the dashboard offers for a key pair, mirroring the API's rules (KAN-30). The API still decides: a button
 * shown here can still be refused, for example when the grace period ends while the page is open.
 *
 * active: everything its algorithm can do. rotated: only verify and decapsulate until the grace period ends,
 * and revoke. revoked: nothing.
 */
export function allowedActions(key, now = Date.now()) {
  const signing = key.algorithm === 'ML-DSA-65'
  const kem = key.algorithm === 'ML-KEM-1024'
  const inGrace =
    key.status === 'rotated' && key.gracePeriodEndsAt != null && now < new Date(key.gracePeriodEndsAt).getTime()
  return {
    sign: signing && key.status === 'active',
    verify: signing && (key.status === 'active' || inGrace),
    encapsulate: kem && key.status === 'active',
    decapsulate: kem && (key.status === 'active' || inGrace),
    rotate: key.status === 'active',
    revoke: key.status !== 'revoked',
    inGrace,
  }
}

/** Limits of the API (FIPS 204 and the request size limit). */
export const MAX_MESSAGE_BYTES = 32 * 1024
export const MAX_CONTEXT_BYTES = 255
/** The longest grace period any server can be set to (ROTATION_MAX_GRACE_DAYS, about ten years). */
export const LARGEST_MAX_GRACE_DAYS = 3650

/**
 * The server's grace period settings from GET /rotation-settings (KAN-49) as { defaultDays, maxDays }, or null when
 * the answer does not have the shape the API gives it. The dashboard never assumes them: they are server settings.
 */
export function readRotationSettings(body) {
  const defaultDays = body?.defaultGracePeriodDays
  const maxDays = body?.maxGracePeriodDays
  const whole = (n) => Number.isInteger(n) && n >= 0 && n <= LARGEST_MAX_GRACE_DAYS
  if (!whole(defaultDays) || !whole(maxDays) || defaultDays > maxDays) return null
  return { defaultDays, maxDays }
}
/** ML-KEM-1024 (FIPS 203): ciphertext and shared secret sizes in bytes. */
export const CIPHERTEXT_BYTES = 1568
export const SHARED_SECRET_BYTES = 32
