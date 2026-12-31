# Development milestones

| Level | Completion criterion | Source implementation | Verification |
|---:|---|---|---|
| 1 | Android debug APK compiles and is installable | Gradle project, Android CI, and debug APK artifact | **Build verified** in Actions run [52913942674](https://github.com/yh192168/YH192-USB-CAMERA/actions/runs/52913942674); phone installation and launch pending |
| 2 | Phone streams over USB through ADB | Loopback TCP server and ADB port-forward workflow implemented | Pending AQUOS sense10 + Windows end-to-end test |
| 3 | Windows receives and displays live frames | Python receiver + PyAV H.264 decoder + preview implemented | Pending real H.264 input and Windows preview test |
| 4 | OBS can use the phone feed | Python receiver can publish frames through pyvirtualcam | Pending Unity Capture and OBS capture test |
| 5 | Feed is a Windows camera device for other apps | Unity Capture DirectShow backend configuration documented and supported by receiver | Pending device enumeration and camera-app compatibility test |
| 6 | H.264 hardware encoding reduces transport cost and can improve CPU load/latency | Android MediaCodec AVC encoder, protocol v2, PyAV decode, bounded low-latency queue implemented | **Source implementation reached.** Real-device encoder selection, bitrate, CPU, latency, FPS, and thermal measurements pending |

## Current stage

**Level 6 implementation source is present and the Android app compiles in GitHub Actions. Level 6 is not yet performance-verified.** Completion of the full hardware milestone requires installing the APK on the AQUOS sense10, capturing a valid H.264 stream over USB, decoding it on Windows, using it in OBS/other apps, and recording measured FPS, bitrate, CPU, latency, and phone temperature. See TESTING.md for the acceptance checklist.
