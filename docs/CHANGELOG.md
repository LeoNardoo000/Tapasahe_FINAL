# Tapasahe - what changed

Version 1.2.0 (versionCode 3). Everything below was added or fixed after the original "Tapasahe_updated" project.

## Version 1.2.0 - ID check for discounted accounts
- **Registering as Student, PWD or Senior Citizen now needs a photo of the matching ID.** The client takes a photo with the camera or uploads one from the gallery, and agrees that the photo is used only to check the discount.
- The account is created right away and the client sees **"Your account is registered. Waiting for the discount approval."** on the registration screen and on the dashboard. The regular fare applies until the discount is approved.
- **New Discounts tab for the admin** (with a badge for waiting requests): open the ID photo, then Approve (the account switches to the discounted fare) or Reject with a reason. The client sees the result on the dashboard and can send a new photo after a rejection.
- The photo is shrunk before it is stored and **deleted as soon as the admin decides**. Decisions are written in the audit log.
- Accounts the admin creates in Add Account, and discounted accounts that already existed, are not affected.
- New Firebase rules for `DiscountRequests` and `DiscountIDs` (re-publish docs/firebase-rules.json).

## Client
- **Transaction history.** New History tile and a SEE ALL button on Recent activity. Shows everything on the account (rides, top-ups, starting deposit, older payouts), newest first, grouped by day, with filters: All, Rides, Top-ups, Other.
- **Top-up through GCash.** The old simulated checkout (which gave free balance) is gone. Load now shows the loader's GCash name and number (with a COPY button), asks for the amount and the number the client pays from, then opens the GCash app. The dashboard shows "being processed" until the loader confirms, then approved or rejected.
- **Starting balance is now 200 pesos** for every new account (the admin's Add Account form fills in 200 for clients and 0 for other roles).
- **Low-balance reminder.** A phone notification when the balance drops below 50 pesos. Sent once per drop and re-armed after a top-up. Works with the app closed (checked about every 15 minutes) and asks for notification permission on Android 13+.
- **Card requests have their own conversation.** In the Inbox there are two chips: Messages and Card requests.
- **Greeting banner** after login can be swiped away (sideways or up) and still disappears by itself.

## Operator
- **Payouts.** The old cash-out is replaced by a request-based payout. The operator chooses Cash at the booth, or GCash (enters GCash name and number). Minimum 100 pesos. The amount is taken off the balance when requested and returned if rejected. Only earnings up to yesterday can be requested. One payout in progress at a time. Operators keep 100% of fares.

## Loader (new role)
- A separate account created by the admin, with its own login button on the welcome screen.
- **Booth tab:** tap the client's card (or type the UID) and load an amount paid in cash.
- **Top-ups tab:** approve or reject clients' GCash top-up requests.
- **Payouts tab:** GCash payouts to send (with COPY and a reference-number box), cash payouts to hand over, and what the admin owes the loader.
- **My GCash tab:** the GCash name and number clients pay to.
- Phone notification when a GCash payout is approved and must be sent (not for cash payouts).

## Admin
- **Payouts tab:** approve or reject payout requests, see what is owed to the loader and record that the loader was paid back, and a Money check (what the loader should be holding, today and all time, plus consistency checks).
- **Messages and Cards are now separate tabs**, each with its own unread badge. Messages keeps the filters (Client, Operator, Forgot password).
- New "Loaders" filter and "Loader" role in Add Account.
- A red banner appears while the default admin password is still in use.

## Removed
- Client Withdraw and all client withdrawal handling.
- Operator Cash Out screen and buttons, and the admin Withdrawals tab.
- The simulated payment checkout.
- The demo operator account (OP001 / 1234) that used to be created automatically.

## Security and reliability
- **Login limit:** 5 wrong attempts, then a 60-second wait (per login type on that phone, kept after closing the app).
- **Transactions sync fixed.** Transactions were never downloaded from Firebase, so rides paid on an operator's phone never showed on the client's phone. They are now loaded, and top-ups and starting deposits are uploaded too.
- **Transaction keys fixed.** Phones numbered transactions 1, 2, 3 and overwrote each other in Firebase. Each transaction now gets a unique key.
- Approvals use Firebase transactions so a top-up or payout cannot be approved, paid or returned twice.
- New Firebase rules (docs/firebase-rules.json): deny by default, transactions and audit logs cannot be edited or deleted, payout and top-up status can only move forward, field checks everywhere.
- Backups of app data are turned off (a restored session or lockout counter would be a risk).
- Build fix: a function name clash on the loader screen (setLoaderTarget) was corrected.

## Release preparation
- Version 1.1.0 (code 2).
- Release signing through keystore.properties (see keystore.properties.example).
- proguard-rules.pro added (shrinking is still off).
- .gitignore now excludes keystores; build folders and local.properties are not shipped in the zip.
- docs/DEPLOYMENT.md explains how to publish the rules, build the signed APK and set up the first day.
