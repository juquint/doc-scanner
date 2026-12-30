# DocScanner

An Android app that scans paper documents to PDF, imports PDFs that exist already, and files them in folders the user controls.

## Language

### Filing documents

**Archive**:
The directory the user has chosen to hold all their folders and PDFs.
_Avoid_: Library, root, storage

**Import**:
Taking a copy of a PDF that exists already, for example from an email, into the **Archive**. It is not a scan, but leads to a document like any other.
_Avoid_: Upload, download, add

**Document date**:
The day the sender issued a document. It is never the due date, the service period or the day it was scanned, and a document can have none.
_Avoid_: Scan date, creation date, file date

**Sender**:
The organisation or person who issued a document. It is never the recipient. A service provider that mails or bills on someone's behalf counts only if the document shows no one else as its issuer.
_Avoid_: Issuer, author, company

**Learned sender**:
A **Sender** the user has entered or corrected after a scan or during an **Import**, which the app recognises on later documents by its **Sender marks**.
_Avoid_: Known sender, contact, correction

**Sender mark**:
Something printed on a document that points to its **Sender**, such as a web domain or an IBAN. A mark can turn out to be shared by several senders.
_Avoid_: Feature, fingerprint, identifier

**Kind**:
What a document is, such as "Rechnung" or "Steuerbescheid". The app recognises the kinds of a fixed list. Each of them has a German and an English term, and both name the same kind. The user can enter other kinds, which have only the term they entered. A document can have no kind.
_Avoid_: Type, category, document class

**Suggested name**:
The name the app proposes for a new scan or an **Import**, made of its **Document date**, **Kind** and **Sender** as far as they are known, whether the app recognised them or the user entered them.
_Avoid_: Default name, generated title

**Document text**:
The text the app has read from the pages of a document, used to search it. It can contain recognition errors and is never shown as a whole.
_Avoid_: Content, full text, OCR result

**Unread document**:
A document whose **Document text** is missing, incomplete or older than its PDF, so that the search can miss it. The app reads it later by itself.
_Avoid_: Waiting document, pending document, unindexed document

**Unreadable document**:
A document whose PDF itself cannot be read, because of a password or damage, until the file changes. The search finds it only by its name and details, and it does not count as an **Unread document**.
_Avoid_: Failed document, broken document, locked document

**Passage**:
The short piece of the **Document text** around a match, which the search shows with its page.
_Avoid_: Snippet, excerpt, hit

**Selection**:
The documents the user has picked in the list to share, move or delete them together. A document stays in it when the search or a filter hides it.
_Avoid_: Marked documents, multi-select, batch

### Backing up

**Backup**:
The copy of an **Archive** in its **Backup location**: the PDFs and a data file with what they do not contain, such as **Document date** and folder colours. It is only written from the phone, never read back except by a **Restore**.
_Avoid_: Sync, mirror, cloud copy

**Backup page**:
The page in the **Backup location** that shows the **Backup** in the browser of a PC, to find and open documents there. It changes nothing itself.
_Avoid_: Web view, website, viewer

**Backup location**:
The second directory, outside the **Archive**, that the user has chosen for the **Backup**. It holds the backup of one archive from one phone.
_Avoid_: Target, remote, destination

**Restore**:
Bringing the **Backup** of another phone or archive into this **Archive**, without overwriting what is there. Afterwards the **Backup location** belongs to this archive.
_Avoid_: Import, sync

**Skipped document**:
A document of a **Backup** that a **Restore** could not fetch and that the user chose to go on without. Its PDF stays in the **Backup location** but is not part of the **Backup** any more.
_Avoid_: Ignored document, lost document, missing document

**Trash**:
The folder in the **Backup location** for copies of documents that were deleted on the phone. They stay there for 30 days and are not part of the **Backup** any more.
_Avoid_: Recycle bin, deleted items, archive

**Waiting document**:
A document whose PDF or details have changed since they last reached the **Backup location**, or have never been there.
_Avoid_: Pending upload, dirty document, unsynced document

### Working through issues

**Dispatcher**:
The run every two hours that starts issues released for agents, one after the other, and keeps the sessions it started going. It never changes code itself.
_Avoid_: Scheduler, bot, automation

### Verifying changes

**Acceptance check**:
Walking through an issue's change in the running app and looking at the result, before the issue is reported as done.
_Avoid_: Testing (on its own), manual test, QA

**Review**:
Reading an issue's change to compare it with the issue and the project's rules and to look for bugs, done by someone who did not write it. The **Acceptance check** tries the change in the running app instead.
_Avoid_: Check, approval, QA

**Finding**:
A single claim of a **Review** that something in the change is wrong or could be better. It can turn out to be mistaken.
_Avoid_: Error, comment, issue

**Rare bug**:
A bug that can happen in the **Supported setup**, but only if several independent coincidences meet.
_Avoid_: Edge case, minor bug

**Supported setup**:
How the app's two users really use it: their phones, storage, connection and PC. A **Finding** is judged against it.
_Avoid_: Target platform, environment

**Regression test**:
A permanent automated test that pins down behaviour an issue introduced or fixed. It outlives the issue, unlike the **Acceptance check**.
_Avoid_: Testing (on its own), check

**Sample archive**:
A fixed, invented **Archive** that every **Acceptance check** starts from. It never contains real documents.
_Avoid_: Test data, fixtures, demo archive
