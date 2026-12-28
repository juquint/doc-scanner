# Show the backup on a PC through a page file, not a server

The app writes the **Backup page**, `DocScanner.html`, next to the PDFs in the backup location. The user opens it from the network drive in the browser. A browser lets a page opened as a file read no other file, so the app writes the data into the page itself, and writes it again whenever the backup changes. That needs no device that is always on, no `INTERNET` permission and no login of its own.

## Considered Options

- **A server at home**, such as a Raspberry Pi. It would also serve tablets, search across both archives and accept changes from the PC, but someone has to set it up, update and secure it. Out of proportion for two users who only want to find documents on a PC.
- **A server in the app.** Would need `INTERNET`, which we removed, and the phone would have to be reachable.
- **A page that asks for `docscanner-backup.json`.** The user would have to pick the file each time.

## Consequences

- The app replaces every page that has its mark, also one that someone has edited. That is an exception to ADR-0003, which keeps changed copies.
- The page only reads. Changes from a PC (#116) need another way back to the phone.
- The search of the page repeats the rules of the app in JavaScript. Both are tested with the same cases, in `search-cases.json`.
- The page works where the browser can open files from the backup location, which means PCs, not phones or tablets.
