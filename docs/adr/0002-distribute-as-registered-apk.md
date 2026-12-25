# Distribute as a registered APK, not through the Play Store

The app has two users. We hand them a signed APK from a GitHub Release and registered the app with Google under a free limited distribution account, because from 2027 Android makes installing unregistered APKs cumbersome.

## Considered Options

- **Play Store.** Needs a paid account with ID verification, a store listing and reviews, which is out of proportion for two people.
- **Unregistered APK.** Each phone would need ADB or Google's flow with a 24-hour wait.

## Consequences

- The package name `com.quint.docscanner` and the release key are fixed. Changing either means uninstalling the app, which loses folder colours, the documents' date, kind and sender, the learned senders and the backup location. The app then takes its own earlier backup for that of another phone. Losing the key has the same effect.
- Every phone has to be authorised once in the Android Developer Console, up to 50 in total.
- Updates are not automatic: the APK is passed on by hand.
