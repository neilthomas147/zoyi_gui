# Android roadmap

Target: ZOYI ZT703S with OpenOSC. The Android project lives in `android/`. Keep the desktop source and the root MIT licence intact. Use the desktop implementation and OpenOSC firmware source to verify SCPI commands and probe optional capabilities before exposing controls.

## Status key

- **Implemented** – Present and checked by a build, software test, or reported device test.
- **Partially implemented** – A subset is present. The notes identify the gap.
- **Planned** – No implementation yet.
- **Requires hardware testing** – Implemented locally and awaiting an instrument or Android device check.
- **Unsupported by current firmware** – The required firmware interface is unavailable for the stated configuration.

## 1. Oscilloscope

| Feature | Status | Notes |
|---|---|---|
| Live dual-channel plot and channel colours | Implemented | USB waveform streaming was confirmed on the Fold. Both-channel rendering and scaling still need a side-by-side check. |
| Independent channel enable, V/div, vertical position, probe ratio, AC/DC coupling | Requires hardware testing | SCPI setters use the existing serialized link. Firmware can refuse to disable the last channel. |
| Bounded timebase picker | Requires hardware testing | Values match the firmware table. Repeated changes and slow timebases need a field check. |
| Horizontal positioning | Requires hardware testing | `TRIG:POS` steps left or right by 10 points or centres at 50%, with readback. Local zoom and pan remain available. |
| Run, Stop, Single, Force, Auto Setup | Requires hardware testing | Commands match the desktop app. |
| Trigger source, level, slope and mode | Partially implemented | Edge controls and acquisition status exist. Firmware-gated pulse, runt, rise/fall and other trigger types need separate editors and tests. |
| Frequency, period, amplitude, Vpp and RMS | Partially implemented | All five are estimated from received samples. Firmware-computed measurements and comparisons against the meter remain. |
| Time and voltage cursors | Requires hardware testing | Touch drag and delta readouts are present. |
| Overview, zoom, CSV and PNG | Partially implemented | Overview and CSV use the received samples. Complete record transfer, Android save picker and PNG export need verification. |
| Waveform persistence, reference storage and overlay, fullscreen | Requires hardware testing | Five-frame persistence, one app-private reference slot and a plot-only fullscreen mode. Validate overlay alignment and system bars on the Fold. |
| Rendering, USB and power performance | Partially implemented | Bounded point requests, clipped drawing, serial worker and recent-capture rendering. Profile refresh rate, allocations and USB traffic on physical devices. |

## 2. Touch and adaptive layout

| Feature | Status | Notes |
|---|---|---|
| Native buttons and setting feedback | Requires hardware testing | Native buttons, dialogs and command feedback. |
| Horizontal and vertical pinch change instrument settings | Requires hardware testing | Adjust mode locks the dominant axis and sends one bounded range change on release. Inspect mode remains the default. |
| Waveform drag changes instrument position | Requires hardware testing | Adjust mode moves horizontal trigger position or selected-channel vertical offset. Inspect mode pans the capture viewport. |
| Direct trigger and cursor drag | Requires hardware testing | Release the trigger marker to queue a meter command. |
| Long press for measurements and optional double-tap Auto Setup | Requires hardware testing | Double-tap resets the viewport by default. Auto Setup requires opt-in. |
| Detent haptics and user toggle | Requires hardware testing | Time picker detents and confirmed range changes can give haptic feedback. |
| Compact panel, bottom sheet, rapid instrument switching | Planned | |
| Expanded persistent controls, configurable panels, external display | Planned | |
| Portrait, landscape, Fold and tablet continuity | Partially implemented | The tester used a Galaxy Z Fold8 Ultra folded and unfolded, in portrait and landscape. The Activity handles size and orientation changes. Session retention through Activity recreation and verification on other form factors remain. |

## 3. USB and diagnostics

| Feature | Status | Notes |
|---|---|---|
| USB host, permission, firmware identity | Implemented | Manual Connect locates the CDC interface, requests permission, asserts DTR and reads `*IDN?`. |
| Detection on attach, detach notification, automatic reconnect | Planned | Current screen detects failures via reads and can reconnect manually. Verify repeated unplug/replug while streaming and while stopped. |
| Command queue, timeout, interrupted stream recovery | Partially implemented | One worker, bounded control queue and binary framing. Synthetic recovery test passed. Test timebase changes, long acquisitions, and repeated connection loss. |
| Capability detection and safe `SYST:PAR` lifecycle | Planned | Desktop probes `SYST:CAP?` and `SYST:PAR?` and tracks parallel-mode ownership. Android needs matching negotiation and session handling. |
| Parallel panels on firmware without `SYST:PAR` | Unsupported by current firmware | Applies when the connected build lacks the command. Use sequential mode switching and mark inactive panels. |
| Hidden diagnostics and export | Planned | Identity/capabilities, USB info, command log and timing, waveform and render rates, errors, drops, reconnects and log export. |

## 4. Multimeter, generator and dashboard

| Feature | Status | Notes |
|---|---|---|
| DMM modes and ranges | Planned | Audit DC/AC volts and current, resistance, continuity, diode, capacitance, frequency, supported extras, auto/manual range, units, overload, REL and hold against desktop and firmware. |
| DMM display, statistics, history, logging, alerts and CSV | Planned | Gate intervals and modes by capabilities. |
| Generator waveform, frequency, amplitude, offset, duty and output | Planned | Verify each setter and legal ranges. Never restore or enable output automatically. |
| Frequency presets, user presets, theoretical preview and scope monitoring | Planned | Keep preview visibly distinguished from measured output. |
| Resizable multi-panel dashboard and mode switching | Planned | Design around reported capabilities and the connected instrument mode. |

## 5. Recording, appearance and demonstration

| Feature | Status | Notes |
|---|---|---|
| Named sessions, waveform/DMM/config recording, notes and markers | Planned | Use bounded buffering and streamed storage. |
| Reference files, replay, session export and sharing | Planned | Android document picker and share sheet. Document waveform format and JSON metadata. |
| Individual CSV and PNG | Requires hardware testing | The document picker saves a received capture or plot screenshot without broad storage permissions. |
| Dark, light and black themes | Partially implemented | Current dark appearance is fixed. |
| Channel colours, line thickness, grid, glow, type/control sizes, haptics and presets | Planned | |
| Optional GRBR branding with upstream attribution | Planned | |
| Labelled offline demonstration | Planned | Sine, square, triangle, dual channel, trigger, DMM and generator. Simulation must be an explicit mode. |

## Order of work

1. Finish the scope controls, measurement readouts, persistence, references and fullscreen. Verify repeated Time changes, Stop/Run, and unplug/reconnect on the Fold and ZT703S.
2. Add distinguishable instrument gestures with feedback, then adaptive compact and expanded layouts.
3. Separate USB session ownership from the Activity. Add reconnect, capability negotiation and scoped parallel-mode handling.
4. Add DMM, generator, and the capability-aware dashboard.
5. Add session recording/playback/export, demonstration, diagnostics and appearance options. Finish with hardware and lifecycle regression testing.

## References

- [Desktop GUI and MIT licence](https://github.com/fletto2/zoyi_gui)
- [OpenOSC documentation](https://github.com/bve/OpenOSC/wiki)
- [OpenOSC firmware SCPI implementation](https://github.com/bve/OpenOSC/tree/main/src/scpi)
