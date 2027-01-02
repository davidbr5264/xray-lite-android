# XrayLite (Android)

Lightweight Android VPN client powered by a cut-down Xray-core using its native TUN inbound, built in GitHub Actions. It supports **VLESS + REALITY + Vision** only.

## Quick Start
1. Push this repository to GitHub.
2. Go to **Actions → Build XrayLite APK** to build the split APKs. Each architecture is its own artifact: `XrayLite-arm64-v8a` (most phones) and `XrayLite-armeabi-v7a` (older 32-bit ones).
3. Or push a version tag (e.g. `git tag v1.0.1 && git push origin v1.0.1`) to publish a signed GitHub Release.

## Import a node
Copy a `vless://` REALITY link (or Xray JSON), then tap **Paste from clipboard**. It replaces the current config. With several links, only the first is imported.

## Quick Settings tile
Pull down Quick Settings, tap edit, and drag the **XrayLite** tile into place. Connect once in the app first, so that the node is saved and VPN permission is granted.

## Per-app proxy
Settings > Per-app proxy: all apps, only selected apps, or all except selected. Apps outside the VPN are not protected. With **Block connections without VPN** enabled in Android, they get no network at all.

## Share over LAN
Settings > Share over LAN lets other devices on your hotspot or Wi-Fi use the tunnel. On the other device, set a SOCKS5 or HTTP proxy to the address, port, user and password shown. It works only while connected, and only for apps that use the proxy settings. It is not transparent tethering.

The link from that device to the phone is **not encrypted**, so others on the same network may see the traffic and password. Use it on your own hotspot or a trusted network. Only private IPv4 source addresses are accepted.

## Security
- Traffic is blocked if the core fails to start. For protection across reboots and app crashes, enable **Always-on VPN** and **Block connections without VPN** in Android settings.
- **Bypass local network** (on by default) sends LAN IP addresses directly, unproxied. Turn it off to block them. Discovery (mDNS/casting) and `.local` names may still not work.
- DNS uses HTTPS through the proxy.
- Only VLESS + REALITY + Vision nodes are accepted.
- The config is encrypted with an Android Keystore key.

## Version
Set `appVersionName` in `gradle.properties` (`major.minor.patch`, minor and patch 0-99). Tag builds take the version from the tag. `versionCode` is derived from it, so each release must be higher than the last.

## Release signing
Add these repository secrets (Settings > Secrets and variables > Actions): `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
Tag builds fail without the keystore; other builds fall back to the debug key.

For local signed builds, create `keystore.properties` in the project root (git-ignored) with `storeFile`, `storePassword`, `keyAlias`, `keyPassword`.

Back up the keystore. Without it you cannot ship updates to installed copies.

## Notes
- `core/` builds `xcore.aar` (`core/build.sh`). `core/_override` replaces Xray's protocol registry so unused protocols are not linked.
- To update Xray, change its version in `core/go.mod`. The build fails if `core/config.go` no longer matches Xray's own config loader.
- Loop prevention is handled via `VpnService.Builder.addDisallowedApplication(packageName)`.
- The VPN runs in its own `:vpn` process, so the UI can be freed while connected. Settings shared between the two are in `settings.json`; only the UI process writes it.
