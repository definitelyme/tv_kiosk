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

## Signing

Already configured. Four repository secrets are set:

| Secret | Holds |
|---|---|
| `KIOSK_KEYSTORE_BASE64` | the keystore itself, base64-encoded |
| `KIOSK_KEYSTORE_PASSWORD` | keystore password |
| `KIOSK_KEY_ALIAS` | `releaseKey` |
| `KIOSK_KEY_PASSWORD` | key password |

The keystore is binary, so base64 is the only way to carry it in a secret. The
workflow decodes it to `$RUNNER_TEMP` at build time and it never touches the repo.
The other three are stored as plain secret values — base64 would add nothing, since
a secret is already masked in logs.

They are **secrets, not Actions variables**, on purpose: variables are stored and
displayed in plaintext and appear unmasked in logs, which is no place for a signing
password. Change any of them in Settings → Secrets and variables → Actions.

### The keystore itself

```
~/.android-keystores/tv_kiosk-release.jks
```

Certificate `CN=Brendan, OU=TV Kiosk, O=definitelyme`, RSA 4096, alias
`releaseKey`, valid to January 2054, SHA-256 fingerprint
`55d667fe457e9b52877cb3aac2708dca5bef41d6f3c60a8c507726e431dae165`.

**Back this file up somewhere durable.** It is outside the repo and ignored by
`.gitignore`, which means nothing in version control protects it. Lose it and this
app can never be updated again — Android refuses to install an APK whose signing
certificate differs from the installed one, so every future release would require
an uninstall, taking app data with it. That is also why CI must never generate a
keystore per run.

### Changing the password

Changing `KIOSK_KEYSTORE_PASSWORD` alone will break the build. The secret only
tells Gradle what the password *is* — the keystore has its own copy. Change both:

```bash
keytool -storepasswd -keystore ~/.android-keystores/tv_kiosk-release.jks
keytool -keypasswd -alias releaseKey \
        -keystore ~/.android-keystores/tv_kiosk-release.jks

# then re-upload, since the file changed
base64 -i ~/.android-keystores/tv_kiosk-release.jks | tr -d '\n' \
  | gh secret set KIOSK_KEYSTORE_BASE64
gh secret set KIOSK_KEYSTORE_PASSWORD   # enter the new password
gh secret set KIOSK_KEY_PASSWORD
```

Rotating the password is safe. Replacing the *keystore* is not — the signing
identity is what installs have to keep matching.

### Local builds

`app/build.gradle.kts` wires up a signing config only when `KIOSK_KEYSTORE_FILE`
points at a file that exists, so local builds and unsigned CI builds keep working
without it. To build signed locally:

```bash
export KIOSK_KEYSTORE_FILE="$HOME/.android-keystores/tv_kiosk-release.jks"
export KIOSK_KEYSTORE_PASSWORD='…'
export KIOSK_KEY_ALIAS=releaseKey
export KIOSK_KEY_PASSWORD='…'
./gradlew :app:assembleRelease -PkioskVersionName=v1.0.0
```

A signed build produces `app-release.apk`; an unsigned one produces
`app-release-unsigned.apk`. Verify with
`apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk`.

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
