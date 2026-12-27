# Robolectric, not an emulator, for acceptance checks

Acceptance checks have to run the same way in cloud and local sessions, and cloud containers have no hardware virtualisation. We therefore run the real `MainActivity` under Robolectric as the mandatory stage, and use an emulator only locally, for what Robolectric cannot prove.

## Considered Options

- **Emulator with software CPU emulation in the cloud.** Tried in December 2026. The 13 device tests passed in about 2 minutes on a slim test image, but hung when a Gradle build ran alongside. On the full image, booting took almost 4 minutes and screenshots of the app stayed black.
- **Robolectric.** The 10 screen tests took about 10 seconds, and the real app produced correct screenshots.

## Consequences

- The storage behind the archive, the folder picker, the scanner result, and drawing and recognising the pages of a PDF are stand-ins, so a pass shows that our code is right, not that Android plays along.
- Issues touching those parts cannot be fully accepted in a cloud session.
