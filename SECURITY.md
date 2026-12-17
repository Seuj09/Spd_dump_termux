# Security & Build Verification Policy

## Verifying Official Android Releases

Official release APKs are published exclusively on [GitHub Releases](https://github.com/Seuj09/Spd_dump_termux/releases) and signed with Seuj09's permanent 4096-bit RSA release certificate:

- **Package ID:** `io.github.seuj09.spdhost`
- **Signing Certificate SHA-256:**
  ```text
  60:60:14:D7:4E:EB:11:A5:DE:CF:2E:0E:2B:81:D7:66:4E:1B:E1:7F:77:70:26:51:46:D2:F5:03:52:76:76:FE
  ```

You can verify any APK before or after installing:
1. **In-app:** Open **Settings -> Build Info** and confirm it displays **Official Seuj09 signed release** with the SHA-256 above.
2. **CLI (`apksigner`):**
   ```sh
   apksigner verify --print-certs spdhost-app-<ver>-release.apk
   ```
3. **Checksums:** Compare `sha256sum` of every release asset against `SHA256SUMS` from the same GitHub Release tag.

If an APK downloaded from Telegram, YouTube, or a mirror shows **Unofficial or re-signed build** or a different SHA-256 fingerprint, **do not flash your phone with it**.

## Reporting Vulnerabilities, Safety Bugs, or Fake Builds

- **Flashing safety bugs / security issues:** Open a GitHub Security Advisory (preferred for sensitive issues) or a detailed GitHub Issue with device SoC, exact app/CLI version, and exported logs.
- **Fake / rebranded / closed-source copies violating GPL-3.0:** Report the link in a GitHub Issue or contact `@Seuj09` via GitHub with screenshots/APK hashes so action can be taken.
