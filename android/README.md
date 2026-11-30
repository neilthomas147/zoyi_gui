# ZOYI Scope for Android

This prototype displays live oscilloscope waveforms from a ZT703S or ZT706S running OpenOSC 0.21.9 or later. It uses the same SCPI framing and voltage conversion as zoyi_gui. Use the on-screen acquisition buttons and the Time, CH1, CH2, and Trigger menus to control the scope. The Position menu moves the horizontal trigger position. The Time picker accepts OpenOSC timebase steps from 10 ns/div to 20 s/div. Pinch on the waveform to zoom into the capture, drag to pan, and double-tap to reset the view.

## Scope controls

- **Trigger** selects edge mode, source, slope, or sweep. In edge mode, drag the green handle to move the trigger level.
- **CH1 / CH2** also control vertical position and probe attenuation. Match the attenuation to the physical probe.
- **Measure** selects the channel for frequency, period, amplitude, Vpp, RMS, and voltage cursors. Measurements are estimates from the received samples.
- **Cursors** adds draggable time or voltage markers. The overview shows the received capture and the current zoom window. Tap the overview to move the window.
- **Display** offers waveform persistence, one saved reference with an overlay toggle, and fullscreen.
- **Save** writes a CSV of the received samples or a PNG of the current plot using Android's document picker.

## Touch gestures

Open **Display → Touch gestures** to switch between Inspect and Adjust. Inspect is the default and keeps the meter settings intact. In Adjust, horizontal pinch changes timebase, vertical pinch changes the selected channel's V/div, and a one-finger drag changes horizontal or vertical position. The gesture locks to one axis and sends the setting on release. Use **Measure** or long-press the plot to choose the active channel. Trigger and cursor handles retain their direct drag behaviour.

Double-tap resets the viewport by default. Auto Setup on double-tap and range haptics are configurable in the same popup.

## Testing

- **Phone** — Samsung Galaxy Z Fold8 Ultra, tested folded on the cover display and unfolded on the inner display. The tester used both portrait and landscape orientations.
- **Instrument** — ZOYI ZT703S running OpenOSC, connected directly to the phone over USB-C. Live waveform display was confirmed on this setup. The tester reported that the 0.5.0 scope build worked.
- **0.6.0** — The debug build and all five JVM tests passed. The new Adjust gestures, Auto Setup gesture and range haptics still need an explicit hardware check.

Run `./gradlew testDebugUnitTest` from this folder (or `.\gradlew.bat testDebugUnitTest` on Windows).

## Build and run

1. Open this `android` folder as a project in Android Studio. Use JDK 17 for Gradle and install Android SDK Platform 35 when prompted. The included wrapper uses Gradle 8.9.
2. Select **Build → Build Bundle(s) / APK(s) → Build APK(s)**. Install the debug APK from `app/build/outputs/apk/debug/app-debug.apk` on the phone.
3. On the meter, enable the high-speed clock profile and select **Settings → Files & USB → USB Remote**. Connect the meter with a USB-C data cable.
4. Open **ZOYI Scope**, tap **Connect**, and grant USB access. The app displays the meter identity and available channels. Use **Disconnect** before switching the meter's instrument mode, then reconnect in scope mode.

The project uses the Android USB host API and usb-serial-for-android. Internet access is required to resolve build dependencies from Google Maven, Maven Central, the Gradle Plugin Portal, and JitPack.

From the project folder, a command-line build is also available with `.\gradlew.bat assembleDebug` on Windows or `./gradlew assembleDebug` on macOS and Linux.

Based on zoyi_gui by the original contributors. See the repository MIT licence and OpenOSC documentation.
