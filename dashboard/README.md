# Dashboard (tasks 2.3, 4.1, 4.2 and KAN-33)

React page where a team generates post-quantum key pairs, uses them and reads its audit log. It follows the Key Management
wireframe in the RRD. Built with Vite, React 19 and Vitest.

## Run it

You need Node.js 22 or newer. From this folder:

```bash
npm install
npm run dev
```

Open http://127.0.0.1:5173. The page calls the backend through Vite, so start the backend first
(see the main README). If the backend is not running, the page says so and offers to try again.

The page first asks for an API key. Issue one with the backend's `issue-api-key` command (main README, section 3)
and paste it in. The page checks it with the API before showing any keys. If the key stops working (for example
because it was revoked), the page asks for a key again. **Forget API key** in the header removes it.

To work on the page without the backend, use made-up data instead:

```bash
npm run dev:mock
```

## What it does

Two views, switched in the top bar (the address shows which: `#keys` or `#audit`):

- **Key pairs**: generate a key pair, see the list (25 at a time, **Load more** for older ones), and open a key
  pair with **Show details**. There you can copy
  its ID and public key, and use the actions its state allows (KAN-33):
  - **Encapsulate** and **Decapsulate** (ML-KEM-1024): Encapsulate makes a new 32-byte shared secret and the
    1568-byte ciphertext that carries it. Decapsulate takes a ciphertext (**Use the last ciphertext** fills in the
    one just made) and returns the secret it carries, and says whether it is the same as Encapsulate's. A changed
    ciphertext gives an unrelated secret, not an error (FIPS 203). The secret stays hidden until **Show secret**.
  - **Sign** and **Verify** (ML-DSA-65): the message and the optional context are typed as text and sent as UTF-8.
    The signature comes back as Base64 with a copy button; Verify says "Valid" or "Not valid".
  - **Rotate**: a new key pair of the same algorithm, with a grace period during which the old one can still verify
    or decapsulate. The form shows the server's own default and maximum (`GET /api/v1/rotation-settings`, set with
    `ROTATION_GRACE_DAYS` and `ROTATION_MAX_GRACE_DAYS`); an empty field uses the server's default.
  - **Revoke**: asks once more ("Revoke for good"), since it cannot be undone.
  - **View audit log** opens the audit log for that key pair only.

  A rotated key pair offers only Verify or Decapsulate (until its grace period ends) and Revoke; a revoked one
  offers nothing.
  The API checks the same rules, so a stale page can still be refused, and the page then says why.
- **Audit log**: every key operation of the team, newest first, with filters for action and result, **Load older**
  for older entries (25 at a time), **Refresh** and **Export CSV**. Export CSV downloads every entry that matches
  the filters (not only the rows on screen) as a CSV file, newest first, at most 5,000 entries per file. The file is
  built in the browser from the same audit log API; it can be cancelled while it runs.

## Look and motion (KAN-50)

Signed out, the page opens on a full-screen scene of two slowly drifting lattice glyphs. With a mouse or trackpad, the
cursor becomes a dot in four corner brackets (KAN-51) that lock onto the control under it, clamp on a click and take a
key row's colour, and a button's label decrypts from cipher characters on hover; switching views and signing in
animate with the browser's
View Transitions API. Touch screens, keyboards, browsers without view transitions and the system setting for reduced
motion get the same pages without these effects. Fonts and the grain texture are served from the dashboard itself,
so the content security policy is unchanged.

## Test and build

```bash
npm test          # Vitest, 161 tests: the connection settings (TLS), the API client, the key list and its pages, the key actions, the key exchange, the audit log and its CSV export, the lock-on cursor, the decrypting labels and page transitions
npm run build     # production files in dist/
npm run preview   # serves dist/ on http://127.0.0.1:4173 with the content security policy
```

GitHub Actions runs both on Linux and macOS on every pull request (`.github/workflows/dashboard-ci.yml`).

## How it talks to the backend

The browser only calls `/api/...` on the dashboard's own address. Vite forwards those calls to
`http://127.0.0.1:8080` (see `vite.config.js`), so the backend needs no CORS setting and both stay on this
computer. All calls go through `src/api/client.js`. `src/api/mock.js` returns the same shapes with made-up data.

## How it looks (KAN-28)

A dark graphite theme (`src/styles.css`). Colour sits only on the data: each key pair has a small lattice glyph
drawn from its key ID (`src/components/lattice.js`), blue for ML-KEM, rose for ML-DSA and grey once the key is
rotated or revoked. The same ID always draws the same glyph, so keys are easy to tell apart. The glyph is not a
fingerprint and does not verify a key. A key you just generated settles into its glyph once; with reduced motion
turned on, nothing moves. The key list turns into two-line rows when its panel is narrow (a container query), so
the page never scrolls sideways, down to 320 px. Fonts: Schibsted Grotesk and Martian Mono, bundled from npm.

## Security notes

- The page never receives a private key: the API returns only the key ID, algorithm, status, public key and time.
- Messages, contexts and signatures typed into Sign and Verify stay in the page's memory only. They are never
  stored, logged or put in the address, and they are gone when the form closes.
- The same goes for ciphertexts and shared secrets in Encapsulate and Decapsulate. A shared secret is hidden until
  **Show secret** is pressed, hidden again for every new result and has no copy button, because a copied secret
  stays in the clipboard history. It is gone when the key pair's details close.
- The API key is typed into a masked field and kept in memory only. It is not a password field, so the browser
  does not offer to save it as a login. If you tick "Remember until this browser tab is closed", it is also kept in the tab's `sessionStorage`, which the browser deletes when the tab closes. It is
  never put in `localStorage`, a cookie, the URL, the source code or a committed file.
- The key travels in the `X-API-Key` header, through Vite's proxy on this computer only.
- TLS on this computer (KAN-59, set by the demo's start script when the demo was set up with TLS): with `QL_API_CA`
  (the backend's certificate file) and `QL_API_TARGET=https://...` the proxy talks to the backend over TLS 1.3 and
  trusts that certificate only, no certificate authority. With `QL_TLS_CERTIFICATE` and `QL_TLS_PRIVATE_KEY`,
  `npm run preview` serves the dashboard itself over HTTPS (TLS 1.3 only). The check of the server's certificate is
  never switched off, and a private key file is never accepted as a certificate.
- The production build (`npm run build`, then `npm run preview`) is served with a strict content security policy
  and other security headers, set in `vite.config.js`: script, styles, fonts, the icon and the `/api` calls may
  only come from the dashboard's own address, no inline script runs and no other site may frame the page. The
  end-to-end test runs against this build and fails on any policy violation. `npm run dev` has no policy, because
  Vite's development server needs inline scripts. To serve `dist/` with another web server, send the same headers.
- `.npmrc` sets `legacy-peer-deps=true` because npm 10 crashes on Vitest 5's optional peer dependencies.
  Every peer this project needs is listed in `package.json`.
