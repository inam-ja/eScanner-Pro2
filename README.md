# eScanner Pro V1.0 — 100% True Native Android OBD2 Diagnostics

Lightweight, blazing-fast **pure native Kotlin Android** OBD-II diagnostic & auto-saving trip/fuel economy app (**zero WebView, zero HTML/JS wrapper**) for **113 Indian Car & BS6 Bike/Scooter profiles** plus Custom OBD2 vehicles.

## Key Capabilities (V1.0 Native)
- **100% True Native UI + Theme Colour Engine:** Zero WebView (~15–22 MB RAM, instant launch), custom hardware-accelerated `ArcGaugeView` dials & `SparklineChartView` live charts, 6 flat automotive accent themes (**Steel Blue, Emerald, Racing Red, Amber Gold, Tech Cyan, Graphite** — zero gradients) + **Dark Night Cockpit Mode**.
- **Blazing-Fast Bluetooth ELM327 Engine (<1s to Live Data):** Insecure RFCOMM default with 3.5s/4.8s watchdog timeout, `ATWS` warm-start handshake with silent non-ELM device rejection, saved protocol `ATTP<n>` fast wake, CAN single-frame hints, adaptive 2ms/8ms reads, and async background DTC scan so gauges and trip logging start immediately.
- **Hands-Free Car-ON Background Auto-Wake:** Static `ObdAutoWakeReceiver` (`ACL_CONNECTED`, `STATE_CHANGED`, `BOOT_COMPLETED`) + Android 14/15/16 `connectedDevice` Foreground Service (`ObdForegroundService`) automatically wakes the app in the background when your car turns ON (via ELM327 or Car Stereo Bluetooth trigger), connects to your OBD scanner, and records your trip, fuel burn, distance, and A/C run time using a monotonic `SystemClock.elapsedRealtime()` clock.
- **Strict Read-Only Protection:** Hard-blocks ECU write/coding prefixes (`10`, `11`, `27`, `2E`, `2F`, `31`, `3B`); Mode `04` DTC Clear requires an explicit parked/KOEO safety confirmation.

## Build APK on GitHub Actions
1. Extract `eScanner_Pro_V1.0_Native_Android.zip` and upload all 47 files (including `.github/workflows/build-apk.yml`) to a GitHub repository.
2. Open **Actions** → wait ~2 minutes for **Build eScanner Pro V1.0 Native APK** to complete.
3. Download **eScanner-Pro-V1.0-Native-APK**, unzip, and install `app-debug.apk`.
