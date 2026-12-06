# Finora — live gold, silver & stock prices with alerts

Build: push to GitHub (branch `main`) → Actions builds a signed `Finora.apk` and publishes it as a Release (`build-N`).
Install the APK once; every later build installs over it (same signing key, higher versionCode).
In-app: Settings → Check for update. The repo must be public for in-app updates.
