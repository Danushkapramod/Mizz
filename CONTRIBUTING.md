# Contributing to Mizz

Thank you for helping improve Mizz!

## Principles
- **100% Free & Open Source (FOSS):** Do not introduce proprietary SDKs (no Google Play Services, Firebase, Crashlytics, proprietary payment SDKs, ad networks, or telemetry).
- **Pure OLED Black Design:** Preserve `#000000` canvas surfaces, neutral elevation cards, `1dp` hairlines, tabular monospace readouts, and zero UI emojis.
- **Privacy & Offline First:** Respect `zeroNetworkOfflineMode` cleanly for all network operations.

## Development Workflow
1. Fork the repository and create a feature branch from `main`.
2. Ensure JDK 17 or 21 is active (`JAVA_HOME`).
3. Verify compilation and all unit tests pass before opening a Pull Request:
   ```bash
   ./gradlew assembleDebug testDebugUnitTest
   ```
4. Keep commits focused and clear. Do not commit `local.properties`, `keystore.properties`, or `.jks` files.

## License
By contributing to Mizz, you agree that your contributions will be licensed under the **GNU General Public License v3.0 (GPL-3.0)**.
