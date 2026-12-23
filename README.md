# doc-scanner

An Android app that scans paper documents to PDF and files them in folders you control.

## Releasing

1. On GitHub, open **Actions > Release > Run workflow** and choose `patch` (only fixes), `minor` (new features) or `major` (big change). The first release is always `1.0.0`.
2. After about 10 minutes the signed APK is on the **Releases** page, with the entries from `CHANGELOG.md`.
3. Pass the APK on. Every phone has to be authorised once in the [Android Developer Console](https://android.google.com/developerconsole/developers).

If a run fails, start it again. The exception is a failure in the last step, "Publish release": then publish the draft on the Releases page by hand.
