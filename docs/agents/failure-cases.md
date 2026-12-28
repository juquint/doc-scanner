# Failure cases

What can go wrong around files, stored data and background work, and how likely it has to be to matter. The **Review** works through this for every change.

**Before coding**, work through the checklist yourself: list each realistic or severe case with what the app should do then, and cover it with a test.

## Supported setup

The app has two users. The supported setup is how they use it:

- **Phones**: Pixel 9 Pro XL and Pixel 10 Pro XL with current Android, about 448 dp wide, in portrait and landscape, light and dark, with a font scale up to about 1.3.
- **Language**: German. English texts are maintained too, but a bug seen only in English is at most a **hint** in a review.
- **Archive**: one per phone, on the phone's own storage.
- **Backup**: on the user's FRITZ!Box, each phone in a folder of its own. The app reaches it through Android's folder picker and the app CIFS Documents Provider, over Wi-Fi, mobile data or a VPN. A slow connection, and one that drops at any point, belong to this setup.
- **PC**: Windows 10 with Chrome, for the backup page and the PDFs in the backup location. A PDF can be open there while the app wants to change it.
- **New phone**: a restore, after which the old phone is no longer used.

CIFS Documents Provider returns a whole folder listing or fails, and never marks one as still loading. Its document IDs contain the path, so renaming changes a document's URI. (Checked in its source, commit `edb2cab`, December 2026.)

Everything else is outside, above all an archive on the FRITZ!Box or with another storage provider, several archives on one phone, phones that share a folder, small or split screens, very large fonts, and other browsers. The app may still allow it. A bug that needs any of this is not judged by the marks: `review.md` says where it goes.

## Checklist

Take every step of the change that reads, writes or waits, and ask for each:

- **Stop**: what is left if the app is killed right here, and does the next start recover?
- **Failure**: what if this access fails, or succeeds but its answer is lost? Does the app say what really happened, and does a retry work?
- **Overlap**: what if the user, a background run or a reload does something else meanwhile? Is a value read before the wait still true after it?
- **Outdated view**: what if the file, folder or setting has changed since the screen or the database last saw it, for example in the backup location from a PC?
- **Leftovers**: what of the previous scan, document, archive or attempt can still be there: input, selection, database rows, unfinished files?
- **Siblings**: which other places do the same thing, and do they have the same weakness?

## Realistic or rare

- **Realistic**: happens in normal use, or after a single disturbance. All that follows from one disturbance counts as one: a dropped connection can cost an answer and the next listing too.
- **Rare**: needs several independent coincidences.
- **Severe**: PDFs, details or files of the user's are lost, the app gets stuck, or it does something the user has switched off.
