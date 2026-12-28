# XrayLite (Android)

Lightweight Android VPN client powered by Xray-core's native TUN inbound (`2dust/AndroidLibXrayLite`), built in GitHub Actions.

## Quick Start
1. Push this repository to GitHub.
2. Go to **Actions → Build XrayLite APK** to build the split APKs (`arm64-v8a` and `armeabi-v7a`).
3. Or push a version tag (e.g. `git tag v1.0.1 && git push origin v1.0.1`) to publish a signed GitHub Release.

## Version
Set `appVersionName` in `gradle.properties` (`major.minor.patch`, minor and patch 0-99). Tag builds take the version from the tag. `versionCode` is derived from it, so each release must be higher than the last.

## Release signing
Add these repository secrets (Settings > Secrets and variables > Actions): `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
Tag builds fail without the keystore; other builds fall back to the debug key.

For local signed builds, create `keystore.properties` in the project root (git-ignored) with `storeFile`, `storePassword`, `keyAlias`, `keyPassword`.

Back up the keystore. Without it you cannot ship updates to installed copies.

## Notes
- `libv2ray.aar` is downloaded automatically during CI from `2dust/AndroidLibXrayLite` releases (`XRAY_LITE_TAG`).
- Geo databases are left out of the APK. Remove `ignoreAssetsPattern` if you add `geoip:`/`geosite:` rules.
- The pasted config is saved in app-private storage.
- Loop prevention is handled via `VpnService.Builder.addDisallowedApplication(packageName)`.
- If `CoreCallbackHandler` signatures differ in a newer `libv2ray.aar`, adjust `XrayVpnService.kt` accordingly.
