# Bank sync (Enable Banking)

Expenses > Bank sync reads your card and account payments from your bank and lists them as drafts in the Expenses screen. It uses [Enable Banking](https://enablebanking.com), a PSD2 account information service, with read-only access. You create your own Enable Banking application, so no developer account or server of ours sits between your phone and the bank.

Status: built and unit tested with a fake client and a mock server. It has not run against the real Enable Banking API or a real bank, and the Keystore key code has not run on a device (see [What is unverified](#what-is-unverified)).

## Set up on the phone only

No computer is needed. Use the phone browser for the Enable Banking site, and the app for the rest. The app shows these steps on the Bank sync screen.

1. In the Enable Banking Control Panel, create a NEW application. Choose "Generate outside the browser and import public certificate".
2. In the app, tap "Generate key". The key pair is created inside the Android Keystore. Copy or share the certificate (or save it to a file) and paste it into the Control Panel. Only the public certificate leaves the app.
3. Set the redirect URL of the application to `https://localhost/callback`.
4. In the Control Panel, link your own bank account to the application (production, restricted to your own accounts).
5. Copy the application id from the Control Panel into the app and save it.
6. In the app, load the banks, search yours (the field starts with "Caisse d Epargne", accents and case are ignored), and tap Connect. Sign in at your bank and approve.
7. Delete the older application you made in the browser (one whose key was generated there), and the key or certificate file in Downloads. Nothing in the app needs them.

## The redirect

The application is registered with `https://localhost/callback`, which leads nowhere on a phone. Two ways to get back to the app:

- **In-app page (default).** The bank login opens in a WebView inside the app. When the bank navigates to the callback address, the app stops the navigation, never loads it, and reads the `code` and `state` from it. JavaScript is on (bank pages need it). Cookies, storage and the cache are wiped when the page closes.
- **Open in browser, then paste.** The browser ends on a connection error page at localhost. Copy the whole address from the address bar and paste it into the "Finish the connection" field. The code alone also works. Use this when your bank asks to approve in its own app and does not return to the WebView: app-to-app approval cannot be followed from a WebView, so the page may stay blocked. This path is the reliable one for the Caisse d'Epargne app.

In both cases the `state` the app made for this login must match (a different one is refused and the code is never traded), and a state works once. A bare pasted code takes the stored state of the login in progress, so it cannot be checked against the address. The login in progress survives the app being closed.

## What the sync does

- Reads each account from its last sync day minus 7 days (30 days at the first sync), pages included.
- Only debits become drafts. **Credits and refunds are not imported.**
- A draft is not an expense. You confirm it (as it is, or after editing), link it to an expense you already saved, or dismiss it (with undo). Dismissed movements are remembered and never come back.
- The same movement is recognised by the bank id, else by date, amount and label. A pending movement that becomes booked updates its draft, it does not make a second one.
- If an expense already exists with the same amount, a close date and a similar merchant, the draft says so and offers "Link to existing expense". Linking creates no expense.
- After you save a receipt or another expense that looks like the payment of a draft, the app asks "Link to existing bank draft?". It never links by itself.

### Deferred debit cards

With a deferred debit card the bank shows each payment on a card account and one monthly total on the current account. If the connection has a card account (`CARD`), its payments are imported and the monthly total is skipped when its label says so (card plus words such as DIFFERE or RELEVE) or when it equals the sum of the card payments of the previous 40 days. This is a heuristic: a total worded differently, or one that does not match the fetched payments, shows as a draft and you can dismiss it. If the bank exposes no card account, the monthly total is the only line and the individual payments are not available. This is a known limitation.

## Automatic sync

Switch on "Sync automatically" and choose 1 to 4 times a day. Android runs it as periodic background work on a network connection: every 24, 12, 8 or 6 hours, never under 6. The app starts at most 4 background syncs a day. The work is inexact and later in battery saver.

- New drafts produce one notification. Without the notification permission the drafts are still listed.
- When the consent has ended, the app posts a "reconnect" notification instead of syncing, at most once a day.
- The consent lasts the bank's maximum minus 10 minutes, at most 180 days (90 days if the bank does not say). The screen shows the end date and a Reconnect button from 7 days before it. Reconnecting keeps your drafts, and does not import the history again, because accounts are keyed by a hash of the IBAN, not by the session.
- Disconnect ends the session at Enable Banking (best effort) and always removes everything stored on the phone, and stops the periodic work. Your drafts and expenses stay. "Delete all data" of the Expenses module also deletes the bank drafts, disconnects and deletes the key.

## Security model

| What | Where | In a backup |
| --- | --- | --- |
| Private key (RSA 2048, sign only) | Android Keystore, not exportable | No |
| Certificate (public) | Shown on screen, shared by you | n/a |
| Application id, session id, accounts (masked IBAN), consent end, login in progress | One value in the encrypted secret store, in the Keystore-backed `SecretStore` | No. The backup tests assert that it is not exported |
| Sync settings (on or off, times a day, last sync time) | Plain preferences, not in the settings allow-list | No |
| Bank drafts, imported movement keys | Room table `bank_transaction`: amount, currency, date, cleaned label, bank id, 12 hex characters of a SHA-256 of the IBAN | Yes, with the rest of the database, like expenses |

- The session id is a credential, so it is never in Room and never copied by a backup.
- The Room table has no IBAN, no session, no code and no token. The bank labels it keeps (merchant names) are as sensitive as expenses are. Cloud backup is off for the whole app (`data_extraction_rules.xml`), and a backup you make yourself contains the table.
- A token (RS256, at most 1 hour, here 50 minutes) is made for each request batch. It is never stored or logged. Error messages carry no token, code, session id, IBAN or response body. Network errors are reduced to their class name because their text can hold the URL.
- Reads only: the app never asks for payment initiation.
- The WebView only opens https pages, keeps no cookies after it closes, and has no JavaScript bridge.

## Revoke and delete

- In the app: Disconnect. This ends the session at Enable Banking when the network allows it.
- At your bank: remove the Enable Banking consent in the bank's app or website (the "partners" or "data sharing" settings). This always works, even if the app is gone.
- At Enable Banking: delete the application in the Control Panel. Its certificate and consents go with it.
- On the phone: uninstalling the app deletes the Keystore key.

## What is unverified

- Real Enable Banking responses. Field names come from the published API description, and an ended consent is recognised by the words EXPIRED, REVOKED or CLOSED in a 401, 403 or 422 answer.
- The Android Keystore code: key generation, the self-signed certificate export and signing. Robolectric has no Keystore provider, so tests sign with a software key through the same interface and check the token layout and signature.
- Choosing the Caisse d'Epargne entry in the real bank list, and what its login does inside a WebView (see "The redirect").
- The deferred-debit heuristic on real data.
- The notification, share, save-to-file and WebView screens have not run on a device. Their logic is in plain classes that are unit tested.
- Enable Banking's real per-day limit. The app keeps to 4 background syncs a day, which is the usual limit for access without the user present, but this was not checked against your account.
