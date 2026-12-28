# IV Hub Helper — Android Floating Overlay App

100% **offline** Kotlin Android app (**no `INTERNET` permission** — guaranteed **0 bytes** of mobile data) that hovers over the **SportyBet Android app** and reads visible England Instant Virtuals fixtures (`CRY vs NFO`, etc.) directly off the screen using Android's `AccessibilityService` + `SYSTEM_ALERT_WINDOW`.

## Included Features
- **Zero data usage:** All `380` PL pairs are bundled in `app/src/main/assets/pl_hub_data.json`.
- **Auto screen reading:** `FixtureAccessibilityService` scans visible text nodes for `XXX vs YYY` pairs, `Total Odds`, and betslip `15x+` counts.
- **Draggable floating card (`260dp` compact mobile layout):** Finger-drag header anywhere, tap **`−`** to collapse, **`×`** to close.
- **Modes:** `Cal`, `Tight-8`, `Core-4`, `Rot A/B/C`.
- **Panels:** `Flexi Odd` sweet-spot badge (`≤ 3.55`), `Core-4` count, `15x+` bomb counter, `Tendency` score, **`Top 2-Leg Hybrid Double`** (`#1 1X2` + `#2 DC`, plus `3.0x+` straight hint), and persistent **Session Tracker** (`+ Won`, `− Lost`, Skip history, Stop-Loss Alert at `4L` or `-₦100`).

## How to Get the `.apk` (No Local Android Studio Needed!)
Because this PC does not have JDK / Android SDK installed, you have **two easy build options**:

### Option A — Free Cloud Build via GitHub Actions (Recommended)
1. Create a new GitHub repo and push this folder (`IVHubHelperAndroid`) to `main`.
2. Open the repo's **Actions** tab → click **Build Debug APK**.
3. Wait ~2 minutes → download **`iv-hub-helper-debug-apk`** (`app-debug.apk`).
4. Copy `app-debug.apk` to your Android phone and install it.

### Option B — Build Locally with Android Studio
1. Install **Android Studio** (includes JDK 17 + Android SDK 34).
2. Open `C:\Users\User\.gemini\antigravity\scratch\IVHubHelperAndroid`.
3. Click **Build → Build Bundle(s) / APK(s) → Build APK(s)**.

## Phone Setup After Installing APK
1. Open **IV Hub Helper**.
2. Tap **1. Grant Display Over Other Apps** → toggle ON.
3. Tap **2. Enable Screen Reader (Accessibility)** → find **IV Hub Helper Screen Reader** → toggle ON.
4. Tap **3. Start Floating Overlay**, then open the **SportyBet** app → Instant Virtuals.

*(Note: if SportyBet's native Instant Virtuals screen renders inside a custom canvas/WebView whose text nodes are hidden from Accessibility, let me know and we can add an optional offline **ML Kit OCR** screen-capture fallback.)*
