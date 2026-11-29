# Deploying Tapasahe

## 1. Firebase (do this once)
1. **Authentication > Sign-in method:** make sure **Anonymous** is enabled. The app signs in anonymously.
2. **Realtime Database > Rules:** open docs/firebase-rules.json, paste the whole content into the rules editor and click **Publish**. Without it the new features (top-ups, payouts) are blocked.
3. Database location is Singapore (asia-southeast1). Do not change it.
4. Old data: look in the database for a `Withdrawals` node with any request marked PENDING. Those clients already had the amount taken off. Settle them by hand (return the balance or pay them), because the app can no longer process withdrawals.
5. Optional but recommended: in Project settings > Usage and billing, set a budget alert.

## 2. Build the release app
1. Open the project in Android Studio and let Gradle sync.
2. Create a keystore once (keep it and its passwords safe and backed up; if lost, updates can no longer be installed over the app):
   `keytool -genkey -v -keystore tapasahe-release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias tapasahe`
3. Copy `keystore.properties.example` to `keystore.properties` (next to `settings.gradle.kts`), put the keystore file next to it and fill in the passwords.
4. Build: **Build > Generate Signed App Bundle / APK > APK > release**, or run `./gradlew assembleRelease`. The APK is in `app/build/outputs/apk/release/`.
5. Install the APK on each phone (allow "install unknown apps"). Use the same APK on every phone.

Notes
- The application id is `com.example.rfidpaymentsys` and is tied to `google-services.json`. It is fine for installing APKs directly. Publishing on Google Play needs a different id (Play rejects `com.example`), which means registering a new Android app in Firebase and replacing `google-services.json`.
- Shrinking (R8) is off on purpose, because it was not tested with the USB card reader.

### ID photos and privacy
ID photos are personal data. They are stored in the Firebase database only until the admin approves or rejects the request, and then deleted. Because logins are checked inside the app and not by Firebase, any signed-in copy of the app could read a photo while it is stored. Keep decisions quick, tell clients what the photo is used for (the registration screen has a consent box), and follow your organization's data privacy rules. A stronger setup (per-user Firebase logins, with only the admin able to read the photos) is recommended before large-scale use.

## 3. First day checklist
1. Log in as admin (user ID ADMIN001, password `admin123`) and **change the password immediately** (the red banner and the gear icon).
2. Create the **loader** account (Add Account > Loader). Log in as the loader and set the GCash name and number on the My GCash tab.
3. Create or approve the operators.
4. Check the fare rates (Fares tab).
5. Test each flow once with a small amount: register a client, load at the booth, load through GCash, ride payment, operator payout in cash and through GCash, and low balance.
6. Plug the card reader into the loader's phone and into each operator's phone and tap a card.

## 4. Daily routine
- Loader: approve GCash top-ups after checking the GCash app, load booth cash, pay approved payouts.
- Admin: approve payout requests, open the Payouts tab Money check at closing and compare it with the cash drawer and the GCash wallet, and pay the loader back for cash payouts.

## 5. Known limits
- The app cannot see GCash. The loader must check the GCash app before approving a top-up.
- Logins are checked inside the app, not by Firebase, so a technical user could still edit their own data in the database. Real protection needs per-user Firebase logins and server code.
- The 5-attempt login limit is per phone.
- The low-balance and payout notifications are not instant when the app is closed (about every 15 minutes, and Android may delay them).
- Records saved before this version are not in the cloud, so the Money check consistency lines can show a difference.
