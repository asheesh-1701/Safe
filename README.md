# Safe

Safe is an Android password manager built with Kotlin and Jetpack Compose.

## Features

- 4–6 digit PIN setup and PIN-protected app access
- Optional biometric fingerprint or face unlock
- Password captures organized by category
- Edit, delete, search, and reveal individual passwords
- AES-GCM encryption for locally stored capture payloads
- Android Keystore-backed local encryption key
- Password-protected encrypted export and import
- Modern adaptive Material 3 interface

## Security model

The app stores only encrypted capture payloads in Room. A device-bound AES-256 key is held by Android Keystore. Portable backups use PBKDF2-HMAC-SHA256 (240,000 iterations) with a random salt and AES-256-GCM with a random nonce.

## Build

Open the project in Android Studio, set `ANDROID_HOME` if necessary, then run:

```bash
./gradlew assembleDebug
```

Requirements: Android Studio/AGP-compatible JDK 17 and Android SDK 35.
