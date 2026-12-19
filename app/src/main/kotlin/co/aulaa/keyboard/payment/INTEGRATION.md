# Aulaa payment panel — integration architecture & API contract

This package (`co.aulaa.keyboard.payment`) contains the Aulaa payment feature and connects to the FlorisBoard base through four seams:

## 1. Show the panel from the Smartbar (`ImeUiMode.AULAA`)

- `ImeUiMode.AULAA(3)` is registered in `dev.patrickgold.florisboard.ime.ImeUiMode`.
- `ImeActions.ShowAulaaPanel` (`@fl:action/show_aulaa_panel`) and `ImeIcons.AulaaPanel` (`@fl:icon/aulaa_panel`) are wired in `ImeActions.kt`, `ImeIcons.kt`, `Icon3.kt`, `displays-implied.xml`, and `QuickAction.kt`.
- `QuickActionArrangement.Default` sets `ShowAulaaPanel` as the default `stickyAction` on the Smartbar, and `QuickActionArrangement.Serializer` ensures existing arrangements include `ShowAulaaPanel`.
- `ImeWindow.kt` renders `AulaaInputLayout()` when `activeImeUiMode == ImeUiMode.AULAA`, matching the active Floris theme's day/night mode (`activeTheme.config.isNightTheme`).

## 2. Commit the link into the active editor (`onCommitText`)

- In `ImeWindow.kt`, `AulaaInputLayout` implements `onCommitText` by calling `imeController.updateStateBlocking { emitText(link.asK3String()); state = state.copy(flags = state.flags.withImeUiMode(ImeUiMode.TEXT)) }`, inserting the link directly into the active text field (WhatsApp, Instagram, Telegram, etc.) and returning to the keyboard layout.
- Inside `PaymentPanel.kt`, an inline compact numeric keypad (`InlineAmountNumpad`) allows entering custom nominals directly inside the IME window without requiring a second soft keyboard.

## 3. Production HTTP API client (`HttpAulaaApi`)

`HttpAulaaApi` implements `AulaaApi` over `HttpURLConnection` + `kotlinx.serialization.json` against the final backend contract:

| `AulaaApi` method | HTTP endpoint | Scope / Auth |
|-------------------|---------------|--------------|
| `claimPairing(code, deviceName)` | `POST /v1/keyboard/pairing/claim` `{code, device_name}` | Public (returns `aulakb_<64_hex>` + merchant/device/projects/`pay_base_url`) |
| `createTransactionLink(projectId, amount, orderId, expiredAt)` | `POST /v1/transactions` `{project_id, amount, order_id?, expired_at?}` | `Bearer <device_token>` (`transactions:create`) |
| `transactionStatus(id)` | `GET /v1/transactions/{id}` | `Bearer <device_token>` (`transactions:read`) |
| `listProjects()` | `GET /v1/projects` | `Bearer <device_token>` (`projects:read`) |
| `listProducts(projectId, query)` | `GET /v1/products?project_id=...` | `Bearer <device_token>` (`products:read`) |
| `unpairSelf()` | `DELETE /v1/keyboard/device` | `Bearer <device_token>`; revokes only the calling device. `204` = revoked, `401` = already revoked (both treated as success) |

- `expired_at` (custom expiration) is an RFC 3339 instant, 3 minutes to 48 hours ahead on the server clock. The panel offers the dashboard's presets (1/3/6/12/24/48 jam) plus a custom duration stepper (5 menit–48 jam); "1 Jam" omits the field so the server default (60 minutes) applies.
- "Putuskan Perangkat" calls `unpairSelf()` first and wipes the local session only after the server confirms or permanently refuses; on network/5xx errors the session is kept so the user can retry. The pairing screen also calls `listProjects()` once per session and clears the local session on `401`, so a device revoked from the dashboard stops showing as connected.

- Shareable links use `pay_base_url` from the pairing claim response (default `https://payment.aulaa.co`):
  - Transaction invoice link: `{pay_base_url}/pay/{invoice.id}`
  - Product checkout link: `{pay_base_url}/buy/{product.id}`

## 4. Pairing + Android Keystore token storage (`AndroidKeystorePairingStore` & `AulaaScreen`)

- `AndroidKeystorePairingStore` encrypts the `PairingSession` (including `device_token`) with a hardware-backed AES-256-GCM key (`co.aulaa.keyboard.pairing_aes_key`) in `AndroidKeyStore`.
- `AulaaAttestation` generates an Android Keystore Hardware Key Attestation v1 proof (`cert_chain` + ECDSA signature over `aulaa-pairing-v1:<NORMALIZED_CODE>:<DEVICE_NAME>`) on every `POST /v1/keyboard/pairing/claim` request so the backend can verify that the caller is an official APK signed by Aulaa's release keystore (`OID 1.3.6.1.4.1.11129.2.1.17`).
- `AulaaScreen` (`Routes.Settings.Aulaa`, accessible from the top of `HomeScreen` or via the "Hubungkan Perangkat" button in the keyboard panel) handles pairing claims (manual 8-character code or `aulaa-keyboard://pair?code=...` QR deep link), project syncing, device unpairing, and displays the APK Signing Certificate SHA-256 digest for backend configuration.
- A pairing link only carries a `code`, and opening one never pairs by itself: the user confirms the code first, because claiming someone else's code would route payments to that account.
- The API address is fixed at build time (`DEFAULT_API_BASE_URL`). Requests carry the device token, so the address is never read from a link, a QR code, or stored settings. Unofficial builds change the constant.
