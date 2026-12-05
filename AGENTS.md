# WeTypeCursorFix Project Rules

## 1. Modern Xposed API Only
- Always use **Modern Xposed API** (`io.github.libxposed:api:102.0.0`) with `app/src/main/resources/META-INF/xposed/` (`module.prop`, `java_init.list`, `scope.list`).
- Never downgrade to legacy Xposed API 82 (`de.robv.android.xposed:api:82` + `assets/xposed_init`), which is deprecated and ignored by modern LSPosed builds.

## 2. WeType Hotfix (Tinker) Compatibility
- Target package `com.tencent.wetype` uses Tinker hotfix patches that may replace the initial `ClassLoader`.
- Always verify `app.classLoader` after `Application.attach` / `Application.onCreate` and re-install hooks if the target class reference changes.
- Prefer signature/pattern discovery via `DexKit` with a fallback to known symbols; avoid fragile literal-constant filters in `DexKit` queries.

## 3. Physical-Dimension Ergonomics
- All cursor swipe thresholds, step distances, and velocities must be computed in **physical millimeters (`mm` / `mm/s`)** using `DisplayMetrics.xdpi` / `ydpi`, never as percentages of screen width/height.

## 4. Permissions & Defensive Hook Safety
- Keep `android.permission.VIBRATE` declared in `AndroidManifest.xml` and wrap `Vibrator` / `XposedInterface` hook callbacks with defensive error handling (`runCatching` / `ExceptionMode.PROTECTIVE`) so target app stability is never compromised.

## 5. Build & CI
- When no local Android SDK (`ANDROID_HOME`) is available, build APKs via GitHub Actions (`.github/workflows/build.yml`) by pushing commits to `origin` (`https://github.com/nothingshiru/WeTypeCursorFix.git`).
- A local copy of the target WeType APK may be placed at `reference/wetype.apk` (git-ignored) for offline DEX/signature inspection; never commit `.apk` binaries to Git.


