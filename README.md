# GTA Translator — Android USB capture test

This repository contains the first Android prototype for direct USB UVC HDMI capture.

## Current stage
- Detect USB UVC capture devices.
- Request Android USB permission.
- Attempt to open and preview the HDMI capture stream.

**Not implemented yet:** subtitle OCR, text queue, translation, or text-to-speech. This build is only a capture test.

## Build APK
1. Open the **Actions** tab.
2. Select **Build Android APK**.
3. Press **Run workflow** (or wait for the workflow to start after a push).
4. Open the completed workflow run.
5. In **Artifacts**, download **GameCaptureVoice-debug-apk**.
6. Extract the ZIP and install `app-debug.apk` on the Android phone.

The workflow also runs automatically when changes are pushed to `main`.

## Notes
- Connect the HDMI capture card to the phone using USB-C OTG.
- The capture card must support standard UVC.
- The first build may fail if the UVC library API or dependency is incompatible; inspect the Actions build log before treating the APK as ready.
