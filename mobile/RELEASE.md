# Prepare beta builds locally

Both clients must use the same public HTTPS hostname as the approved VPS.
From the repository root set the public build inputs in your shell.

| Variable | Value |
|---|---|
| `APHRODITE_HOST` | Exact lower-case public DNS name, without port, path or scheme |
| `APHRODITE_VERSION` | Three numeric components such as `0.2.0` |
| `APHRODITE_BUILD` | A new build number from 1 through 9999, higher than the last release |
| `BUNDLETOOL_JAR` | Android only, absolute path to the team's trusted local bundletool JAR |
| `APHRODITE_TEAM_ID`, `APHRODITE_BUNDLE_ID`, `APHRODITE_PROFILE_UUID` | iOS only, existing Apple team ID, registered app identifier and UUID of a locally installed distribution profile |

Use Node 22 or later. Run the tests and the matching preflight.

```sh
node --test mobile/test/*.test.mjs
node mobile/release.mjs android
node mobile/release.mjs ios
```

Preflight checks the syntax of public inputs and rejects placeholders.
It does not contact the VPS, inspect signing keys or verify domain ownership.
Check the deployed hostname against `SITE_NAME`, valid TLS and the release
record. Open these paths signed out on the production origin and verify
operator details, language, the registration mode and the support address.

| Listing or review item | Public path |
|---|---|
| Support and feedback | `/beta#help` |
| Privacy | `/privacy` |
| Account deletion | `/delete-account` |
| Terms and community rules | `/terms` and `/rules` |
| Current registration state | `/web/beta` |

The mobile CI workflow compiles an unsigned Android release bundle and an
unsigned iOS device release with the reserved test hostname `ci.aphrodite.invalid`.
It verifies the embedded adapters and host without uploading packages. These
checks do not exercise signing, push delivery or physical phones.

The iOS asset catalog uses the Android Garden launcher artwork. The
[privacy manifest](ios/PrivacyInfo.xcprivacy) covers the app's local
native notification preference under Apple's [required reason for UserDefaults](https://developer.apple.com/documentation/technotes/tn3183-adding-required-reason-api-entries-to-your-privacy-manifest).
Review the privacy report from the actual archive, the embedded site's data
flows and store disclosures together before submission.

## Build on the appropriate machine

Use a clean checkout. Set `OUTPUT` to an existing private directory outside
the checkout with permissions 0700. Run only the matching build command.

```sh
node mobile/release.mjs android --build "$OUTPUT"
node mobile/release.mjs ios --build "$OUTPUT"
```

* Android needs the [development tools](README.md#android), unzip, bundletool
  and a populated offline Gradle cache for the release variant. Provision the
  optional Firebase client file locally for FCM. Never include a service account.
  The command validates the **unsigned AAB**, package, release mode, version,
  host in the compiled application and both bundled scripts. Sign the verified
  bundle separately using the existing upload-key process before distribution.
* iOS needs macOS, Xcode, XcodeGen, an existing distribution identity in
  the keychain and a matching profile with production push entitlements.
  The command prepares a **signed local archive** using manual provisioning.
  It verifies the signature, production push environment, team, version,
  identifier, host, app-bound domain and both scripts. Match the production
  APNs bundle and environment on the VPS. Export is a separate operator step.

The helper builds in a fresh directory, records non-secret build metadata in
`build.json` and never uploads to either store. Keep artifacts private.
Confirm the final build and revision with the [physical phone checks](../ops/devices/README.md).
Review permissions, age restrictions, listing text, screenshots, support
coverage, data disclosures and store submission requirements before release.
