# doc-scanner

An Android app that scans paper documents to PDF and files them in folders you control.

## Releasing

1. On GitHub, open **Actions > Release > Run workflow** and choose `patch` (only fixes), `minor` (new features) or `major` (big change). The first release is always `1.0.0`.
2. After about 5 minutes, or longer right after a merge, the signed APK is on the **Releases** page, with the entries from `CHANGELOG.md`.
3. Pass the APK on, not the mapping file next to it. Every phone has to be authorised once in the [Android Developer Console](https://android.google.com/developerconsole/developers).

The release needs a passed CI run on `main` for the same code. Right after a merge it waits for that run, and if CI failed it publishes nothing.

If CI failed, get it to pass on `main` before you start the release again. If the release itself fails, just start it again, with the following exceptions. If "Set version and changelog" fails, the message names what has to be corrected in `CHANGELOG.md` first. If the last step, "Publish release", fails, look at the Releases page and publish the version there by hand if it is still a draft.

A run can also end just after GitHub has accepted the new version, for example if you cancel it during "Commit changelog and tag". The release is finished then, but still a draft. The draft alone does not show whether GitHub had accepted the version, so start the workflow again. Only if it stops at "Stop if the last release is still a draft", publish the draft it names by hand. Otherwise the push did not arrive, and the new run makes the release.

If "Commit changelog and tag" fails every time because GitHub refuses the push to `main`, the ruleset for `main` is the cause (**Settings > Rules > Rulesets**). It must not require a pull request, and the required check `CI passed` must accept any source or GitHub Actions. If that does not help, remove the required check for the duration of the release.

### Trying a release first

Run the same workflow with **Trial** ticked, on any branch. It publishes nothing and runs no tests: the signed APK is under **Artifacts** on the page of the run, for 7 days. It installs over the real app and keeps its data, and the next release installs over it if you choose the same `patch`, `minor` or `major` for both. The app can only open its data if the database fits, so the branch must be up to date with `main`, the next release must contain the branch if it changes the database, and any further change to a database that was on a phone needs a new version number. Going back to the previous release means uninstalling the app, which loses folder colours, the documents' date, kind and sender, the learned senders and the backup location. The app then takes its own earlier backup for that of another phone.

### Reading a crash report

Release builds shorten the names in the code. Each release has a `DocScanner-<version>-mapping.txt.gz` that turns them back. Unpack the one of the version that crashed and run `retrace` from the Android SDK command-line tools:

```
retrace DocScanner-<version>-mapping.txt crash.txt
```

A trial shows the same version in the app as the release after it, but needs the mapping from its own run. Save that one if you keep using the trial for longer than 7 days.
