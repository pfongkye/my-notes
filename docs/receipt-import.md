# Receipt import and linking

Receipts can enter the Expenses module from other apps and from a folder, are read in the background like a photo, and can be linked to the bank line that paid them. Nothing is ever linked without your tap.

## Importing receipts from shop apps

### Intermarche

1. Open the receipt in the Intermarche app.
2. Tap **Download**. The app saves a PDF.
3. Open the PDF.
4. Tap **Send** or **Share**.
5. Choose **Import as receipt** in the list of apps.

The app shows "2 receipts imported, reading in background" (or "1 already imported"), and the receipt appears under the receipts to check in Expenses once read. Several PDFs or images can be shared at once.

Instead of sharing, you can save the PDF in a folder that the app watches (see below).

The same steps work for any shop app that can share a PDF or an image. PDF, JPEG, PNG, WebP and HEIC are accepted, other files are skipped with a message.

### Watched folder

Expenses > Budgets > **Receipt folder**: choose a folder once (Android asks for read access to that folder only). The app lists the files directly inside it (not sub-folders) and imports the PDFs and images it has not seen before.

- It only reads. It never writes, renames or deletes your files.
- It checks when the Expenses module opens (once per app start), when you tap **Check now**, and, if you switch on **Check automatically**, about every 12 hours when the battery is not low. Automatic checks are off by default.
- If Android removes the access (folder deleted, permission revoked), the settings show a warning and nothing is imported until you choose the folder again.
- A receipt is recognised by the SHA-256 of its file. A file already imported by the folder check is never imported again, even if you discarded the receipt. Sharing a receipt that you discarded imports it again. Sharing a receipt that is still waiting or saved says "already imported".

## What is read from a receipt

Beside the products and the total, the reading keeps (when printed): how the receipt was paid (card, meal voucher or lunch card, cash, other such as a voucher or loyalty credit), the total of the discounts, the shop name, address, postcode and town, and the date and time. They are shown on the expense under **Receipt linked** or **Receipt details**.

## Linking a receipt to a bank line

A receipt and a bank line (a draft, or an expense made from the bank) can be the same purchase. The app proposes pairs and you decide. It never links by itself and sends no notification: Expenses shows "N receipts may match a bank line" and a **Receipts to link** screen. A proposal is also shown on the receipt that is waiting and on the bank draft.

### Rules

A bank line is only considered when all of these hold:

- it is a debit in the same currency, not larger than the receipt total;
- the receipt has a date and a shop name, and the shop matches the bank label (the same name, or a known alias such as ITM or Mousquetaires for Intermarche, also Carrefour, Leclerc, Auchan, Lidl, Monoprix, Systeme U, Casino, Franprix);
- the bank date is the receipt day or up to 3 days later (up to 7 days later when the label itself prints the receipt day and month, like "12/03"). A booking before the receipt day is never proposed.

Points (maximum 100):

| Signal | Points |
| --- | --- |
| Shop matches the label | 30 |
| Day and month in the label equal the receipt date | 30 |
| Same day / 1 / 2 / 3 days later | 20 / 16 / 12 / 8 |
| Bank amount equals the card amount, or the total minus voucher, cash and other payments | 30 |
| Bank amount equals the total (no breakdown) | 25 |
| Bank amount is lower than the total | 10 |
| Town or postcode of the receipt is in the label | 10 |
| Time within 45 minutes (only when the bank gives a time, which is rare) | 5 |

70 and more is **Probable**, 40 to 69 is **Possible**. Each receipt shows at most the 3 best lines ("Other candidates"). **Not this one** removes a pair for good. The reasons are listed on each proposal, for example "15.00 EUR paid by lunch card", "Same town", "Date in bank label".

The older "Link to existing bank draft?" offer after saving an expense with the same amount keeps working and has priority: pairs it offers are not proposed again here.

### What linking does

Exactly one expense remains, with the amount the bank took, the title of the shop, the bank date, the products and the receipt file. If you had already saved the receipt as an expense, that one is replaced by the bank one. **Unlink** (on the expense) puts the receipt back in the receipts to link and the expense keeps the bank amount. Both are normal edits, so the household sees them.

## Budget decision

The amount of an expense is **what the card paid from the bank**. Budgets, charts, search and household sync use that amount. A meal voucher, cash, other payments and discounts are shown only on the expense details. Example: receipt 47.80 EUR, 15.00 EUR by lunch card, 32.80 EUR by card: the expense is 32.80 EUR.

## Sync and backup decision

- Household sync: the payment breakdown, the store details and the link stay on the phone. The synced expense carries the amount and the products as before. Reason: an older phone would erase the extra data at its next edit, and the receipt file is never synced anyway. See `household-sync.md` (Limits).
- Backups include them: the whole database is copied, and a backup made before this feature restores fine.

## Privacy

Files are copied into the app's private storage. The reading uses the same on-device or cloud step as other receipts, with the choices you made in Settings. The folder access is read only and limited to the folder you chose. The link proposals are worked out on the phone from its database. Nothing about the links is sent anywhere.

Screenshots: `pr-screenshots/receipt-import-linking/`. Not yet tried with the real Intermarche app or on a device.
