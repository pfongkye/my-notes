# Household sync

Household sync shares your expenses between the phones of a household. The phones talk to each other directly over Bluetooth and Wi-Fi (Google Nearby Connections). There is no account, no server and no cloud copy. It is manual: nothing syncs in the background.

Built and unit tested with an in-memory transport. The real Nearby code, the permission prompt and the QR scanner have not run on two physical phones yet.

## Setup

1. On the first phone open Household sync, from the More menu on the Expenses screen or from Settings, then **Create a household**. The app makes a secret key and shows a QR code.
2. Tap the code area to reveal it. On the second phone open Household sync, choose **Join by scanning a code** and scan it.
3. On both phones tap **Sync now**, within 45 seconds of each other, and keep both on the Household sync screen.
4. For a third phone, tap **Add a phone** on any paired phone to show the code again.

Android asks for the "Nearby devices" permission (Bluetooth and Wi-Fi). It is not used for your location. A rationale is shown first. If you tap "Not now" while creating or joining, the household is still set up and the permission is asked again at Sync now. If you refuse the system prompt, the screen shows an error with an **Open app settings** button.

## What a sync does

Each phone, in turn, asks the other for everything that changed since the last time and applies it. A sync window lasts at most 45 seconds for finding phones. It ends early when 10 seconds pass with no session running after one has finished. A session that has started is allowed to finish, so a window can run longer than 45 seconds. Phones are synced one after another, so data also travels through a phone in the middle: if A syncs with B and then B with C, C gets A's changes without ever meeting A.

The result is one of: done (at least one phone synced), the first error seen, or "nothing nearby". Leaving the screen cancels a running sync. What was received before an interruption is kept and the next sync resumes from there without duplicates.

## Security model

- The household secret is 32 random bytes made on the phone that creates the household. It is stored in the Android Keystore backed secret store and is excluded from backups and cloud backup. It is never sent over the air.
- The QR code is `ideas-household://join?v=1&k=<key>`. Anyone who scans it can read and add your expenses. It is hidden until you tap it, the window is protected from screenshots and screen recordings (FLAG_SECURE) while it is shown, and it hides again when the app goes to the background, when you rotate or recreate the screen, and after 2 minutes.
- Nearby advertises a name made of a household tag and a device id. The tag is derived from the key with HMAC-SHA256, so phones of other households are ignored.
- Every session starts with a hello from each side, then both sides prove they hold the key with an HMAC-SHA256 over a role label, both random nonces, the protocol version and a SHA-256 of both raw hello messages. The hello hash means a man in the middle cannot change the epoch, device id or position fields without failing authentication. The comparison is constant time. If it fails, no data is sent.
- After authentication, every message is optionally gzip compressed (only when it is at least 128 bytes and gets smaller), then encrypted with AES-256-GCM. The session key comes from HKDF-SHA256 over the household key and both nonces. Message counters are implicit and part of the authenticated data, so replay, reordering and reflection fail. Decompression is capped at 256 KB.
- A phone that connects and stays silent cannot hold a sync for long. The phone that accepted the connection waits 10 seconds for each of the first two messages, and the proof must follow the hello within 10 seconds on both sides. Before authentication nothing is trusted, but anyone within radio range who knows the household tag (it is sent in clear) can still make a window take up to about 20 seconds longer for the other phones, one connection at a time.
- Nearby's own link encryption is an extra layer that this design does not rely on. Connections are accepted automatically because the key based authentication above decides who is trusted, not the digits dialog.
- Payloads are framed with a 4 byte counter because Nearby does not guarantee payload order. The receiver reorders them and closes the channel if the gap grows beyond 64 messages. A channel with nothing received for 60 seconds is closed. Connecting times out after 15 seconds.

### Removing a phone and changing the key

**Remove devices and change the key** makes a new key and a new code. Every phone that stays must scan the new code. The limitation: phones still on the old key keep syncing with the removed phone until they scan the new code. There is no automatic key distribution, because a removed phone that still holds the old key could use it to receive the new one. The screen says so after the key is changed. The list of known phones is cleared when the key changes.

### Leaving

**Leave household** (also done by Delete all data) ends a running sync first, then forgets the key and the list of phones. Your expenses stay on the phone and are not deleted on the others. Joining again later does not create duplicates, because every expense keeps its sync identity.

## What is shared

Shared:
- Expenses with their title, amount, currency, date, note, source, quantity, barcode and creation time.
- The category (matched by name, see below).
- Product lines of an expense: name, quantity, unit, unit price, total, discount, and the product name and barcode.
- Edits and deletions.

Not shared:
- Receipt photos and receipt files.
- Bank connection, bank drafts and bank transactions.
- Pending receipts.
- Budgets. They have no stable identity and depend on categories, so each phone keeps its own limits and checks them against the shared expenses. Budget alerts can fire after a sync that adds expenses.
- Settings, search index (rebuilt on each phone), merchant memory and "things already bought".
- Categories as such. A category is created on the receiving phone only when an expense needs it.

There is no "paid by" field: all expenses are shared by everyone.

### Categories and products on receive

A category is matched first by its built-in key, then by its name ignoring case and accents, active categories before archived ones (an archived match is used and not unarchived). If nothing matches, a category is created with the sent icon and color. Renaming or recolouring a category sends nothing by itself. Because categories travel by name, an expense edited later on the phone that renamed the category arrives on the other phones under the new name and creates a second category there, while their older expenses stay in the old one. Rename the category on every phone, or merge the two afterwards. Product lines are matched to existing products by alias, barcode or name, otherwise a new product is made with the sent name and barcode. Received expenses never trigger the "same merchant, other categories" prompt.

## Conflicts

Every change gets a hybrid logical clock stamp (time of the edit plus a counter and the device id), so stamps compare the same way on every phone and an edit that follows another one always wins over it, even if the clocks of the phones differ. A time more than 24 hours ahead of the receiving phone is clamped when it moves the receiving phone's own clock. The received version itself is stored as sent, so every phone holds the same version. A phone with a clock set far in the future therefore makes versions that win against concurrent edits on the other phones until someone edits the expense again (that edit then wins). Keep the clocks of the phones correct.

- **Two edits of the same expense:** the latest edit wins as a whole. Fields are not merged one by one.
- **Delete against edit:** the later of the two wins, whichever it is.
- **Same stamp:** the version already held is kept.
- **Merge and delete tombstones:** see Duplicates below.
- A deletion is kept as a tombstone so that an older live copy relayed by another phone does not bring the expense back. Tombstones are kept for 180 days.

Limit: a phone that has not synced for more than 180 days can bring back expenses that were deleted in the meantime, because the tombstones are gone. Sync at least every few months.

## Duplicates

A new expense that arrives from another phone is compared with the live expenses you already have. If one has the same currency and amount, a date within 2 days, and a similar merchant name, the incoming expense is not added. It is held and listed under **Possible duplicates** (a banner on the Expenses screen and a line on the Household screen show the count). For each pair you see both expenses side by side and choose:

- **Keep both:** the incoming expense is added as a separate expense.
- **Merge:** the expense with more product lines is kept. When both have the same number of lines, the one with the smaller sync id is kept, on every phone, so two phones that merge the same pair never delete both copies. The other expense is deleted on every phone. If the local expense was already deleted on this phone, only Keep both is offered.

Rules that follow from the code:
- Two phones can merge the same pair in opposite directions, when the number of product lines changed between the two decisions. The expense with the smaller sync id then survives on every phone. The phone that kept the other one swaps it for the survivor, so the edits made on that copy since the merge are the ones lost.
- A merge outranks any edit. A merge tombstone beats every other version of the expense regardless of its time stamp. Between two merge tombstones the later one wins. So if one phone keeps both and another merges, the pair ends up merged everywhere.
- An expense that was received from a phone is not compared with the expenses that same phone sent. That phone already holds both and already ruled on the pair, so Keep both does not raise the question again on the other phones.
- A held expense whose match is deleted or merged away is released and added automatically at the end of the next batch.
- An incoming expense that matches a pending bank draft sets the draft's link, so the existing "Link to existing" action offers it. It is never linked without your tap.

## Delete all data and restore

- **Delete all data** does not propagate to the other phones. It wipes the local sync bookkeeping and the phone leaves the household (the key is forgotten). The other phones keep their expenses.
- **Restoring a backup** makes the sync log of the phone start a new epoch on the next sync. The peers notice the new epoch and start again from the beginning with that phone, which is safe because applying a version twice changes nothing. Anything you deleted after the backup was taken can come back from the other phones. The expenses this phone made after the backup was taken, and that the others already had, are sent back to it once. The same holds when a phone rejoins after Delete all data.
- Backups include the sync tables, but not the key. After restoring on a new phone, join the household again by scanning a code.

## Limits

- Manual only, no background service.
- Phones must be within Bluetooth and Wi-Fi range, with both on the Household sync screen at the same time.
- Needs Google Play services (Nearby Connections). Without it the screen says so.
- Keeping the screen on for up to a minute uses some battery.
- Receipt photos stay on the phone that took them.
- The payment breakdown of a receipt (card, meal voucher, cash, discounts), its store details and the link between a receipt and a bank line stay on the phone. The synced expense carries the bank amount and the products. See `receipt-import.md`.
- One expense must fit in one message (about 31 KB after compression, a very large note or receipt text can exceed it). Such an expense is skipped on the sending phone, the rest still syncs, and it stays on the phone that made it.
- Protocol version 1. A phone with an incompatible version stops with a message asking to update both apps.

## Troubleshooting

| Message | What to do |
| --- | --- |
| Nearby devices permission is needed | Open app settings, allow Nearby devices, try again. |
| Google Play services is missing or needs an update | Update it, or the feature cannot be used on this phone. |
| Bluetooth or Wi-Fi could not start | Turn both on. |
| No other phone found | Open Household sync on the other phone and tap Sync now on both within 45 seconds. Come closer. |
| A phone of another household tried to connect | Nothing was shared. Check that you scanned the right code. |
| The other phone does not have the same key | The key was changed. Scan the new code on that phone. |
| Different version of the sync | Update the app on both phones. |
| Connection interrupted | Try again. What was received is kept. |
| This is not a household code, or from a newer version | Scan a code shown by Add a phone, or update the app. |
