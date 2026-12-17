# Trademark & Fork Redistribution Policy

`spdhost` and `Spd_dump_termux` are free, open-source software under **GPL-3.0-or-later**. Forks, community patches, bug fixes, and learning builds are always welcome.

To protect users from fake, tampered, or misleading builds on Telegram, YouTube, and third-party download sites, redistributed forks must follow these simple rules:

1. **Change the name & icon:** Do not publish modified builds under the name **spdhost** or with the official `spdhost` app icon. Choose a clearly distinct name (for example, *MyTool (fork of spdhost)*).
2. **Change the Android package ID:** Do not distribute modified APKs with `applicationId = "io.github.seuj09.spdhost"`. Change `applicationId` in `android/app/build.gradle.kts` to your own namespace.
3. **Credit upstream & share source (GPL-3.0):** Clearly state `"Based on spdhost by Seuj09 (https://github.com/Seuj09/Spd_dump_termux)"`, keep `LICENSE` and `NOTICE` intact, and publish your complete corresponding source code under `GPL-3.0-or-later`.
4. **Do not claim endorsement:** Do not imply that your fork or mirror is endorsed by or affiliated with `Seuj09`.

Personal local builds for testing, debugging, or contributing pull requests back to this repository do **not** need any name or package ID changes.
