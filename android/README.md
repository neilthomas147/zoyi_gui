# ZOYI Scope for Android

This prototype displays live oscilloscope waveforms from a ZT703S or ZT706S running OpenOSC 0.21.9 or later. It uses the same SCPI framing and voltage conversion as zoyi_gui. Set acquisition, trigger, and channel controls on the meter itself.

## Build and run

1. Open this `android` folder as a project in Android Studio. Use JDK 17 for Gradle and install Android SDK Platform 35 when prompted. The included wrapper uses Gradle 8.9.
2. Select **Build → Build Bundle(s) / APK(s) → Build APK(s)**. Install the debug APK from `app/build/outputs/apk/debug/app-debug.apk` on the phone.
3. On the meter, enable the high-speed clock profile and select **Settings → Files & USB → USB Remote**. Connect the meter with a USB-C data cable.
4. Open **ZOYI Scope**, tap **Connect**, and grant USB access. The app displays the meter identity and available channels. Use **Disconnect** before switching the meter's instrument mode, then reconnect in scope mode.

The project uses the Android USB host API and usb-serial-for-android. Internet access is required to resolve build dependencies from Google Maven, Maven Central, the Gradle Plugin Portal, and JitPack.

From the project folder, a command-line build is also available with `.\gradlew.bat assembleDebug` on Windows or `./gradlew assembleDebug` on macOS and Linux.
