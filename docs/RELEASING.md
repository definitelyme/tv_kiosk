# Releasing

Releases are cut by hand from the **Release APK** workflow — Actions → Release APK
→ Run workflow. Nothing releases on push; every run creates a tag, so it has to be
deliberate.

## Choosing the version

Leave the **version** input blank for the common case. The workflow reads the
newest `vX.Y.Z` tag and bumps the patch. With no tags at all it starts at
`v1.0.0`.

Fill it in for anything else — a minor or major bump, or a specific number:

| Input | Tag created |
|---|---|
| *(blank)*, latest tag `v1.0.3` | `v1.0.4` |
| *(blank)*, no tags | `v1.0.0` |
| `1.2.4` | `v1.2.4` |
| `v2.0.0` | `v2.0.0` |

Either form is accepted; the leading `v` is optional going in and always present
on the tag. A version that already has a tag fails the run rather than moving it.

## How the app version is set

The tag drives the version inside the APK. The workflow passes
`-PkioskVersionName=<version>` to Gradle, and `app/build.gradle.kts` turns it into
the `versionName` and `versionCode` that end up in the merged manifest. Nothing is
committed back to the repo — the version is a build input, not repo state.

`versionCode` is packed from the semver as `major*1_000_000 + minor*1_000 + patch`:

| versionName | versionCode |
|---|---|
| 1.0.0 | 1000000 |
| 1.0.10 | 1000010 |
| 1.2.4 | 1002004 |
| 2.0.0 | 2000000 |

Android decides whether an install is an *upgrade* by comparing `versionCode`, not
`versionName`, so this ordering is what makes each release install over the last.
It allows up to 999 minors and 999 patches per major.

A local build with no `-PkioskVersionName` gets `0.0.1` / versionCode `1`,
deliberately below every real release so a dev APK never masquerades as an upgrade.
The workflow re-reads the built APK with `aapt2` and fails if the manifest version
does not match the tag.

## Signing — required for installable builds

Without a keystore the workflow still runs, but publishes
`app-release-unsigned.apk`, which **cannot be installed**. The release notes say so.

Signing matters beyond that: Android refuses to update an app whose signature
changed. Sign every release with the *same* keystore, or each new version has to be
uninstalled and reinstalled, losing app data. Do not let CI generate a keystore per
run for the same reason.

Generate one once and keep it safe — losing it means never being able to update
this app again:

```bash
keytool -genkeypair -v \
  -keystore kiosk-release.jks \
  -alias kiosk \
  -keyalg RSA -keysize 4096 -validity 10000
```

Base64 it for transport through a secret:

```bash
base64 -i kiosk-release.jks | pbcopy
```

Then add four repository secrets (Settings → Secrets and variables → Actions):

| Secret | Value |
|---|---|
| `KIOSK_KEYSTORE_BASE64` | the base64 blob from above |
| `KIOSK_KEYSTORE_PASSWORD` | keystore password |
| `KIOSK_KEY_ALIAS` | `kiosk`, or whatever `-alias` you used |
| `KIOSK_KEY_PASSWORD` | key password (often the same as the store password) |

Keep the `.jks` out of the repo. `app/build.gradle.kts` only wires up a signing
config when `KIOSK_KEYSTORE_FILE` points at a file that exists, so local builds and
unsigned CI builds both keep working.

## What a run does

1. Resolves the version, and fails if that tag already exists.
2. Runs `:app:testDebugUnitTest` and `:app:lintDebug`. A release should not ship
   past a failing suite or a lint error — this project holds a zero-findings bar.
3. Builds `:app:assembleRelease` (R8 and resource shrinking are on) with the
   resolved version.
4. Renames the APK to `tv-kiosk-vX.Y.Z.apk` and verifies its manifest version.
5. Tags the exact commit that was built and pushes the tag.
6. Publishes a release on that tag with the APK attached.

The tag is created *after* a successful build, so a failed build leaves no tag
behind to clean up.
