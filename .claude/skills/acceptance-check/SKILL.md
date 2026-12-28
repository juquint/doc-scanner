---
name: acceptance-check
description: Acceptance check of a change in the running app. Use when an issue that changes visible behaviour or stored data is implemented and about to be reported done, or when the user asks to try or see a change in the app.
---

# Acceptance check

Walk the issue's change through the real app, look at it, and leave a regression test behind. Documentation, build upkeep and pure refactorings skip this: `./gradlew testDebugUnitTest` is enough for them.

## 1. List what to accept

Write down each behaviour the issue asks for, plus the neighbouring behaviour the change could break. Mark every item Robolectric cannot prove:

- the system folder picker, sharing a PDF or opening it in another app, the ML Kit scanner itself
- drawing the pages of a PDF and recognising their text, and with that whether a PDF is locked or damaged
- gestures, the on-screen keyboard, speed, permissions surviving a restart
- Android applying a chosen app language, and the match with its own settings
- Android applying a chosen light or dark appearance, and the start window
- a real update of the app, and the install and update times Android reports for it

Done when every requirement in the issue is on the list.

## 2. Walk through it

Write the walkthrough as a test in `app/src/test/java/com/quint/docscanner/acceptance/`, using `AcceptanceRule`; `ArchiveWalkthroughTest` is the pattern. The rule starts the real `MainActivity` on a fresh sample archive:

- `openSampleArchive()` goes through first-run setup, answering for the system picker
- `finishScan()` continues from a returned scan
- `screenshot("name")` writes `app/build/acceptance/name.png`
- `text(R.string.x)` returns a text in the app's current language
- `deliverLanguageChange()` recreates the activity in the language the app has chosen, which Android would do itself
- `deliverAppearanceChange()` does the same for light and dark, and `isScreenLight()` tells which one is on screen
- `installNew("1.6.0")` and `installUpdate("1.6.0")` set the version and the install times Android would report; `restartApp()` then starts that version
- `archive` gives access to the files on disk, so assert on them as well as on the screen

Extend the sample archive in `SampleArchive` when a change needs other data. Its contents are always invented.

```
./gradlew testDebugUnitTest --tests '*ArchiveWalkthroughTest*'
```

Done when every item not marked in step 1 has been exercised.

## 3. Look at the screenshots

Open every screenshot and compare it with the issue: wording, clipping, overlap, colours, state. A passing test says nothing about these. Show the user the screenshots that matter in the session.

Dialogs are drawn in the top left corner without dimming. That is how the screenshot is taken, not how the app looks.

Done when you have looked at each image and fixed what was wrong.

## 4. Keep the regression test

Trim the walkthrough to the assertions that pin the behaviour. Prove it can fail: undo the change in the app code, see the test go red, restore the change. Then run the whole suite with `./gradlew testDebugUnitTest`.

## 5. Cover the marked items

- **Local session**: follow [LOCAL-EMULATOR.md](LOCAL-EMULATOR.md) for them.
- **Cloud session**: there is no usable emulator (see `docs/adr/0001-robolectric-for-acceptance-checks.md`). Report them as still to be checked locally.

## 6. Report

State **accepted**, or **implemented, not accepted** with the exact gap; in the second case leave the issue open. In the PR, describe in a few lines what was checked.

A PR with a visible change shows it. Once the PR has a number, publish the screenshots that matter and put the printed HTML under "Evidence" in the PR body:

```
.claude/skills/acceptance-check/publish-screenshots.sh <pr-number> app/build/acceptance/<name>.png
```

The images live on the branch `pr-screenshots`, which is never merged, so `main` stays free of them. Publish only screens of the sample archive. If the push is refused, tell the user that the PR still lacks its screenshot and give them the file.

## If the build cannot start

The build needs JDK 25 and the Android SDK (`sdk.dir` in `local.properties`, or `ANDROID_HOME`). Cloud sessions get both from the setup script of the `doc-scanner` environment. If they are missing, the session is probably running in another environment: tell the user to pick that one.
