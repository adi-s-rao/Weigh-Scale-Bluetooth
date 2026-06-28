# Essae DS-252 Scale Reader

A tiny Android app that connects to an **Essae DS-252 (Bluetooth)** weighing scale
and shows **everything it receives**, live, as text or hex.

The DS-252's Bluetooth is a serial-to-Bluetooth bridge (Bluetooth **Classic / SPP**),
so this app connects over the standard Serial Port Profile and dumps the raw stream.

---

## Getting the APK

You don't need to install anything to get the APK — let GitHub build it for free.

### Option A — Build on GitHub (no tools to install)

1. Create a free account at https://github.com if you don't have one.
2. Make a new repository (e.g. `scale-reader`). Keep it Public for free builds.
3. Upload **all the files in this folder** to that repo
   (the "Add file > Upload files" button works; drag the whole folder contents in,
   keeping the structure).
4. Go to the **Actions** tab. The "Build APK" workflow runs automatically.
   If it doesn't, click it and press **Run workflow**.
5. When it finishes (green check, ~3–5 min), open the run and download the
   **ScaleReader-debug-apk** artifact at the bottom. Unzip it — inside is
   `app-debug.apk`.
6. Copy that APK to your phone and tap it to install. You'll need to allow
   "install from unknown sources" for your file manager / browser.

### Option B — Build locally with Android Studio

1. Install Android Studio (https://developer.android.com/studio).
2. Open this folder (`File > Open`).
3. Let it sync, then `Build > Build App Bundle(s) / APK(s) > Build APK(s)`.
4. The APK lands in `app/build/outputs/apk/debug/app-debug.apk`.

---

## Using the app

1. **Pair the scale first**, once, in Android's own Bluetooth settings.
   The pairing PIN for these modules is almost always `1234` or `0000`.
2. Open **Scale Reader**.
3. Tap **Connect**, grant the Bluetooth permission, and pick your scale from
   the paired list.
4. Put weight on the scale (or press its print/transmit key, depending on the
   scale's mode). Everything the scale sends appears in the log with timestamps.
5. **Show as hex** toggles between readable text and raw hex bytes — useful for
   figuring out the exact protocol later.
6. **Share** exports the whole log; **Clear** wipes it.

---

## If it won't connect

- Make sure the scale is paired in Android Bluetooth settings before opening the app.
- Some scales only transmit when set to "continuous" / "stream" output, or only
  when you press a Print key. Check the scale's menu/manual for its output mode.
- The app already tries a fallback connection method used by cheap serial-Bluetooth
  modules, but if it still fails, your unit may use BLE instead of Classic — tell
  me and I'll build the BLE version.

---

## Files

```
app/src/main/java/com/example/essaescale/MainActivity.java   <- all the logic
app/src/main/res/layout/activity_main.xml                    <- the screen
app/src/main/AndroidManifest.xml                             <- permissions
.github/workflows/build-apk.yml                              <- the free CI build
```
