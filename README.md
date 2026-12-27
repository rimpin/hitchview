# Hitch View

A small Android app for an ATOTO S8 head unit (S84G209P, Android 13). It shows the rear camera on
demand, for example to look at a hitch or trailer. The stock Rear View app shows this camera upside
down and ignores the head unit's Rear Mirror setting.

Tap the picture to show the **Flip** button. The choice is remembered.

## Safety

This app is not a backup camera. It shares one camera with the head unit's own backup view, and
version 1.0 froze that view. Close Hitch View before backing up, check that the picture is moving,
and use your mirrors. It has been tested on one head unit only. Use at your own risk.

## Install

1. Download the APK from the [latest release](https://github.com/rimpin/hitchview/releases/latest).
2. Copy it to the head unit (USB drive or browser download), tap it and allow the install.
3. Open Hitch View and allow camera access.
4. While parked, with your foot on the brake, open Hitch View and shift into reverse. Check that the
   normal backup view comes up **and that the picture is moving**. If it is frozen, uninstall the app.

Only for ATOTO S8 units like the one above. It relies on that firmware's reverse signal and camera
number.

## How it shares the camera

When reverse is selected, the head unit's `camerad` service tries to open the camera. That first try
fails but tears down this app's session, and a second try about 0.3 s later succeeds. Calling
`Camera.release()` after that also stops `camerad`'s video. So the app never releases the camera
while in reverse. It waits until reverse has been off for 5 seconds.

## Build

Needs JDK 17 and an Android SDK with build-tools 34.0.0 and platform android-34. Set `ANDROID_HOME`,
then run in PowerShell:

    .\build.ps1

The result, `HitchView.apk`, is signed with your Android debug key
(`%USERPROFILE%\.android\debug.keystore`). Install it with `adb install -r HitchView.apk`.
