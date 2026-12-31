# Development milestones

| Level | Completion criterion | Source implementation | Verification |
|---:|---|---|---|
| 1 | Android APK builds and installs | Android Gradle project and CI build workflow prepared | Pending Android CI / handset build |
| 2 | Phone streams over USB through ADB | Loopback TCP server and ADB port-forward workflow implemented | Pending AQUOS + Windows test |
| 3 | Windows receives and displays live frames | Python receiver + PyAV H.264 decoder + preview implemented | Pending Windows/PyAV test |
| 4 | OBS can use the phone feed | Python receiver can publish frames through pyvirtualcam | Pending OBS capture test |
| 5 | Feed is a Windows camera device for other apps | Unity Capture DirectShow backend configuration documented and supported by receiver | Pending device enumeration and app compatibility test |
| 6 | H.264 hardware encoding reduces transport/CPU cost and latency | Android MediaCodec AVC encoder, v2 transport, PyAV decode, bounded low-latency queue implemented | Pending real-device measurements; not yet claimed as performance-verified |

## Current stage

**Level 6 source implementation is present. Hardware verification is still pending.** The code cannot be marked fully validated until the app builds, runs on the AQUOS sense10, produces a decodable AVC bitstream, reaches OBS through USB, and has measured FPS/bitrate/CPU/latency values. See TESTING.md for the acceptance checklist.
