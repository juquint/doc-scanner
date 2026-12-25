# Failure cases

What can go wrong around files, stored data and background work, and how likely it has to be to matter. The **Review** works through this for every change.

**Before coding**, work through the checklist yourself: list each realistic or severe case with what the app should do then, and cover it with a test.

## Supported setup

- The archive lies on the phone's own storage or on the user's FRITZ!Box. The backup lies on the FRITZ!Box.
- The app reaches the FRITZ!Box through Android's folder picker and the app CIFS Documents Provider, on Wi-Fi or over a VPN. A slow connection, and one that drops at any point, belong to this setup.
- CIFS Documents Provider returns a whole folder listing or fails, and never marks one as still loading. Its document IDs contain the path, so renaming changes a document's URI. (Checked in its source, commit `edb2cab`, December 2026.)

Everything else is outside: other storage providers, and listings that are incomplete because the folder is still loading. A bug that needs one of these is not judged by the marks: `review.md` says where it goes.

## Checklist

Take every step of the change that reads, writes or waits, and ask for each:

- **Stop**: what is left if the app is killed right here, and does the next start recover?
- **Failure**: what if this access fails, or succeeds but its answer is lost? Does the app say what really happened, and does a retry work?
- **Overlap**: what if the user, a background run or a reload does something else meanwhile? Is a value read before the wait still true after it?
- **Outdated view**: what if the file, folder or setting has changed since the screen or the database last saw it, for example from a PC?
- **Leftovers**: what of the previous scan, document, archive or attempt can still be there: input, selection, database rows, unfinished files?
- **Siblings**: which other places do the same thing, and do they have the same weakness?

## Realistic or rare

- **Realistic**: happens in normal use, or after a single disturbance. All that follows from one disturbance counts as one: a dropped connection can cost an answer and the next listing too.
- **Rare**: needs several independent coincidences.
- **Severe**: PDFs, details or files of the user's are lost, the app gets stuck, or it does something the user has switched off.
