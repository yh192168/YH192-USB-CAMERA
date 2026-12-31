# Development log

## 2026-12-31 — Milestone 0.4: encoder diagnostics and decoder lifecycle tests

### Implemented

- Android now logs the selected MediaCodec encoder's hardware/software acceleration classification where Android exposes that information (API 29+), alongside stream dimensions, frame rate, and target bitrate.
- Added H.264 decoder tests for delayed-frame flush behavior and rejection of data after flush.
- Kept hardware-acceleration classification explicitly informational: the actual AQUOS sense10 encoder choice still needs device-log verification.

### Validation

- Python and Android GitHub Actions are triggered by these commits; results are pending.
- No device performance numbers are claimed without physical measurements.


## 2026-12-31 — Milestone 0.3: H.264 reliability hardening

### Implemented

- Preserve SPS/PPS codec-configuration packets in the bounded live queue so they are delivered before the first IDR frame, including when the Windows client connects before MediaCodec finishes its output-format callback.
- On queue overflow, discard dependent frames and resume at a clean key frame while re-queuing the cached codec configuration.
- Add worker/session identity checks and bounded stop/join handling so an old TCP server thread cannot stop or overwrite a newer stream session.
- Clear old stream dimensions and SPS/PPS on stop; the next encoder initialization publishes a fresh format and codec configuration. This avoids reusing stale configuration across codec restarts.
- Allow front/rear camera switching without closing the existing TCP connection. The camera analyzer and encoder are recreated and new SPS/PPS plus an IDR are sent through the existing connection.
- Limit camera frames submitted to MediaCodec to the configured 30 fps, using CameraX monotonic image timestamps.
- On encoder errors, stop repeated retries, report the error to the UI, release the encoder, and reset the analyzer so a later user retry can start cleanly.
- Make the Windows H.264 decoder flush only on normal EOF and close safely on early exit; preview windows are also closed in finally blocks.
- Reject reserved/unknown protocol flag bits and timestamps outside uint64 range.
- Fix Windows setup commands and explicitly document Unity Capture installation.

### Tests and build evidence

- Python GitHub Actions: success, 21 tests passed in run [52915493272](https://github.com/yh192168/YH192-USB-CAMERA/actions/runs/52915493272).
- Android Gradle debug build: success with camera switching and H.264 session fixes in run [52915349169](https://github.com/yh192168/YH192-USB-CAMERA/actions/runs/52915349169).
- Debug APK artifact: [yh192-usb-camera-debug-apk](https://github.com/yh192168/YH192-USB-CAMERA/actions/runs/52915349169); artifact ID 18309705605.
- Retrieved APK SHA-256: `9b59fb55641548e42b95575c5046ebd014c9516ddbb4838fc427dc4421345288`.
- The Android Actions build verifies compilation only. APK installation and camera streaming have not yet been confirmed on the physical AQUOS sense10.
- No real H.264 bitstream has yet been captured from AQUOS sense10 and decoded on Windows. The H.264 decoder unit test exercises incremental input and cleanup with a fake PyAV codec.
- ADB USB transfer, Windows preview, Unity Capture device enumeration, OBS capture, and other Windows camera clients remain untested on physical hardware.

### Known risks

- MediaCodec input plane layout is copied using Image plane row/pixel strides. This requires validation on AQUOS sense10.
- Android encoders may differ in supported input formats and output behavior. The code prefers a reported hardware AVC encoder with flexible YUV 4:2:0 support, but its actual hardware/software selection must be checked in Android logs.
- H.264 decoding, CSD/IDR ordering, rotation, sustained frame rate, and reconnect behavior still need end-to-end verification with a real phone stream.
- Unity Capture is a DirectShow virtual camera, not a custom Media Foundation camera driver. Compatibility with each Windows camera client must be tested.
- Performance claims are intentionally withheld until FPS, bitrate, CPU usage, latency, and thermal behavior are measured.

## 2026-12-31 — Milestone 0.2: H.264 transport and receiver

- Replaced Android JPEG software encoding with platform MediaCodec H.264 encoding from CameraX YUV_420_888 planes via getInputImage().
- Added protocol v2: codec ID, dimensions, frame rate, PTS, rotation, and key-frame/codec-config flags.
- Kept protocol v1 JPEG parsing for backwards compatibility.
- Added Android Annex-B normalization for common length-prefixed AVC NAL units.
- Added Windows PyAV/FFmpeg decoding and shared preview/virtual-camera output paths.
- Added bounded frame buffering and key-frame recovery after backpressure.
- Added a Windows PowerShell launcher and GitHub Actions workflows.

## 2026-12-31 — Milestone 0.1: initial prototype

- Created the Android CameraX preview and loopback TCP server.
- Defined protocol v1 for JPEG frames.
- Implemented the first Python receiver, preview, and pyvirtualcam output.
- Added protocol unit tests and setup documentation.
- Initial Python test result: 10 passed.

## Next validation sequence

1. Install the latest CI-built APK on AQUOS sense10 and verify camera preview and front/rear camera switching while a Windows connection is active.
2. Verify the selected MediaCodec encoder name, hardware/software status, dimensions, and sustained frame rate using Android logs.
3. Confirm protocol v2 handshake and valid Annex-B SPS/PPS + IDR delivery over ADB forward.
4. Confirm Windows PyAV decoding and preview.
5. Confirm Unity Capture appears as a camera device in OBS and another Windows camera application.
6. Measure average and p95 latency, decoded FPS, USB bitrate, Windows Python CPU use, and handset temperature; tune bitrate and key-frame interval from those measurements.
