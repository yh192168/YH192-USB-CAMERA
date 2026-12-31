# Development milestones

| Level | Completion criterion | Source implementation | Verification |
|---:|---|---|---|
| 1 | Android debug APK compiles and is installable | Gradle project, Android CI, and debug APK artifact | **Gradle compilation verified** in Actions run [52915349169](https://github.com/yh192168/YH192-USB-CAMERA/actions/runs/52915349169); install/launch on phone pending |
| 2 | Phone streams over USB through ADB | Loopback TCP server and ADB port-forward workflow implemented | Pending AQUOS sense10 + Windows end-to-end test |
| 3 | Windows receives and displays live frames | Python receiver + PyAV H.264 decoder + preview implemented | Python CI passes; real H.264 input and Windows preview pending |
| 4 | OBS can use the phone feed | Python receiver can publish frames through pyvirtualcam | Pending Unity Capture and OBS capture test |
| 5 | Feed is a Windows camera device for other apps | Unity Capture DirectShow backend configuration documented and supported by receiver | Pending device enumeration and camera-app compatibility test |
| 6 | H.264 hardware encoding reduces transport cost and can improve CPU load/latency | Android MediaCodec AVC encoder, protocol v2, PyAV decode, bounded low-latency queue, SPS/PPS recovery, 30fps input cap, and encoder acceleration diagnostics implemented | **Source implementation reached.** Real-device encoder selection, bitrate, CPU, latency, FPS, and thermal measurements pending |

## Current stage

**Level 6 source implementation and Android compilation are complete. The Python CI suite passes 21 tests. Physical operation and performance are not yet verified.** Full hardware validation requires installing the APK on AQUOS sense10, confirming an actual H.264 hardware-encoder stream over USB, decoding it on Windows, using it in OBS/other apps, and recording measured FPS, bitrate, CPU, latency, and phone temperature. See TESTING.md for the acceptance checklist.
