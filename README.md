# track

track is an Android app that lists what you spend. It reads bank messages on your phone, so you don't have to type every payment in.

I built it as a hobby project for people in India. It is free, has no ads, and is still changing often.

**[Install track](https://track-ota.rahulnixonbit.workers.dev/install/)** (Android 8 or newer, outside the Play Store) · [Privacy](https://track-ota.rahulnixonbit.workers.dev/privacy/)

## What it does

- Turns bank and card SMS into a list of payments, with categories and monthly totals
- Reads payment notifications and Gmail payment emails too, if you turn those on
- Shows card bills, due dates and repeating payments
- Links related messages, so a card bill payment isn't counted as spending twice
- Splits expenses with friends, and tracks money lent and borrowed
- Keeps business and personal accounts apart
- Learns when you correct a name or category
- Locks with your fingerprint, hides amounts, and saves a backup file

## Your data

Messages, emails and payments are read and stored on your phone. They are not sent to a track server.

Split is the exception. If you share a group, its names, expenses and repayments are stored on a server so the other members can see them. They are encrypted there, but the person who runs the server could technically read them.

## What is in this repository

| Folder | What it holds |
|---|---|
| `app` | The Android app, written in Kotlin with Jetpack Compose |
| `core-parser` | Message reading, matching and bill logic, in plain Kotlin with no Android code |

This is a partial release. The full set of bank rules, the tests that depend on it, and the server code are not here yet. A build from this repository uses the sample rules, so it won't read most real bank messages. Adding payments by hand works.

## Build it

You need JDK 17, Gradle 9.9.2 and the Android SDK (platform 37.2). Put your SDK path in `local.properties`:

```
sdk.dir=/path/to/Android/Sdk
```

Then run:

```
gradle :core-parser:test :app:testDebugUnitTest :app:assembleDebug
```

Gmail sign-in, Split notifications and app updates need keys that belong to the released app, so they don't work in your own build.

If you publish your own version, change `SPLIT_API_URL`, `OTA_BASE_URL` and the app ID in `app/build.gradle.kts`, and please run your own server.

## Add a bank

Bank rules live in `app/src/main/assets/rules/our-rules.json`, with a copy in `core-parser/src/main/resources/rules/` for tests. Each rule has the bank's SMS sender codes and a pattern that picks out the amount, account, date and payee. The sample file shows a payment and a credit for a made-up bank.

If you report a message track can't read, replace names, numbers and amounts first. Please don't post real bank messages.

## Licence

track is free software under the [GNU General Public License, version 3](LICENSE). If you share a changed version, you must share its source code under the same licence.

As an additional permission under section 7 of that licence, you may combine track with Google Play services and Firebase libraries and share the result.
