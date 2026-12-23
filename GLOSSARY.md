# DocScanner

An Android app that scans paper documents to PDF and files them in folders the user controls.

## Language

### Filing documents

**Archive**:
The directory the user has chosen to hold all their folders and PDFs.
_Avoid_: Library, root, storage

**Document date**:
The day the sender issued a document. It is never the due date, the service period or the day it was scanned, and a document can have none.
_Avoid_: Scan date, creation date, file date

### Verifying changes

**Acceptance check**:
Walking through an issue's change in the running app and looking at the result, before the issue is reported as done.
_Avoid_: Testing (on its own), manual test, QA

**Regression test**:
A permanent automated test that pins down behaviour an issue introduced or fixed. It outlives the issue, unlike the **Acceptance check**.
_Avoid_: Testing (on its own), check

**Sample archive**:
A fixed, invented **Archive** that every **Acceptance check** starts from. It never contains real documents.
_Avoid_: Test data, fixtures, demo archive
