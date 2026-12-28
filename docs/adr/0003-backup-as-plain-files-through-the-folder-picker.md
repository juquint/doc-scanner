# Back up as plain files through Android's folder picker

The backup of an archive is a folder of ordinary PDFs plus one JSON file, `docscanner-backup.json`, in a directory the user picks. The app writes there through Android's folder picker, and a helper app such as CIFS Documents Provider does the networking. So our app needs no `INTERNET` permission, the copies open on any PC, and another phone or program can read them. ADR-0004 adds a page that shows them.

## Considered Options

- **SMB or WebDAV inside the app.** Would need `INTERNET`, which we removed so that the app itself cannot send documents anywhere.
- **An archive file or an encrypted container.** One changed document would mean uploading everything again, and the files would not open on a PC.
- **Remembering only on the phone what was copied.** A new phone could then restore neither details nor folders.

## Consequences

- The JSON format is read by other phones and programs. A change that older versions cannot read needs a new `format` number, and they then refuse the backup.
- The JSON file names the phone and archive it belongs to. The phone's part is not transferred to a new phone, so a new phone never continues an old one's backup by accident. It does so only after the user has agreed to restore it. Until everything is in the archive, or the user goes on without the documents that cannot be fetched, the JSON file stays the old phone's, and the app keeps apart what it knows about the files there, so an abandoned restore changes nothing. From then on the old phone finds a foreign backup there and stops. The PDFs the user goes on without stay in the location for good, and the JSON file no longer lists them.
- We depend on how well a helper app implements Android's storage protocol. The app therefore writes each file under a temporary name, checks its size and then renames it.
- The app deletes a file only while it still has the size the app has stored for it. A copy that someone has changed on the PC stays, and the app puts a new one beside it, such as `Car policy (2).pdf`. If the helper app reports no sizes, the app has to trust the path instead.
- The copy of a document deleted on the phone goes to the folder `docscanner-trash` and is deleted after 30 days. The storage moves the file itself, so this needs neither time nor space, but a helper app that cannot move files leaves the copy in its folder. Copying the file there and deleting the original worked with any helper app, but we dropped it: one large PDF on a slow connection could use up a whole run, and a full location could never be cleared.
- Anyone who can open the backup location can read the documents.
