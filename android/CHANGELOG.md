# Android changelog

## 0.6.0

- Added an opt-in Adjust gesture mode with axis-locked pinch range changes and one-finger positioning.
- Added long-press measurement options, optional double-tap Auto Setup, and configurable range haptics.
- Kept local zoom and pan as the default Inspect gestures.

## 0.5.0

- Added left, centre and right trigger-position controls, with position readback and firmware bounds.
- Added period and amplitude estimates from received samples. Amplitude estimates the difference between upper and lower sample levels. Peak envelopes lack the sample data needed for period and amplitude.
- Added optional persistence for the previous five captures, one app-private reference capture with an overlay toggle, and fullscreen waveform mode.
- Added JVM tests for measurement estimates and binary reference validation.

## 0.4.0 and earlier

- Added USB CDC waveform streaming, dual-channel plotting, acquisition and channel settings, a bounded timebase picker, and USB stream resynchronization.
- Added pinch zoom and pan, trigger and measurement cursors, capture overview, and CSV and PNG export.
