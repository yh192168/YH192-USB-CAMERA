# Development log

## 2026-12-31 — Milestone 0.3: automatic receiver reconnection

### Implemented

- Added automatic Windows receiver reconnection after phone disconnect, ADB interruption, or a restarted Android stream.
- Added configurable retry delay (default 2 seconds) and a `--no-reconnect` switch for one-shot operation.
- Preserved Esc as an explicit user exit in preview and combined virtual-camera modes, so reconnect logic does not trap the user in a retry loop.
- Removed duplicate Python test definitions that had silently overwritten earlier tests, then added CLI tests for reconnect defaults and options.

### Validation

- Pending GitHub Actions on this commit.
- Hardware reconnect behavior still requires Windows 11 + AQUOS sense10 testing.


## 2026-12-31 — Milestone 0.2: H.264 transport, receiver, and Android build

### Implemented

- Replaced Android JPEG software encoding with platform MediaCodec H.264 encoding from CameraX YUV_420_888 planes via getInputImage().
- Prefer a hardware-accelerated AVC encoder when the device reports one that supports flexible YUV 4:2:0 input; request low encoder latency and disable B-frames where supported.
- Added protocol v2: H.264 codec ID, dimensions, nominal FPS, PTS, rotation, and key-frame/codec-config flags.
- Kept protocol v1 JPEG parsing for backwards compatibility.
- Added Android Annex-B normalization for common length-prefixed AVC NAL units.
- Added Windows PyAV/FFmpeg decoding and shared preview/virtual-camera output paths for JPEG and H.264 sources.
- Added bounded frame buffering and key-frame recovery after backpressure to prevent an invalid P-frame chain from being forwarded indefinitely.
- Preserve stream format and cached SPS/PPS on stop, so a quick stop/start does not wait forever for a format callback that may not repeat.
- Avoid encoding when the phone-side USB stream is stopped, reducing idle CPU use and heat.
- Added a Windows PowerShell launcher for virtual-environment setup, dependency installation, ADB device selection, port forwarding, and receiver startup.
- Added Android and Python GitHub Actions workflows.

### Tests and build evidence

- Python GitHub Actions: success, 16 tests passed (run [52914141519](https://github.com/yh192168/YH192-USB-CAMERA/actions/runs/52914141519)).
- Android Gradle debug build: success on the H.264 implementation with stop/restart handling (run [52914141532](https://github.com/yh192168/YH192-USB-CAMERA/actions/runs/52914141532)).
- Latest debug APK artifact: [yh192-usb-camera-debug-apk](https://github.com/yh192168/YH192-USB-CAMERA/actions/runs/52914141532); artifact ID 18308333097.
- The APK was retrieved and its SHA-256 is fe411a3f794f97f0b8c6b5f3b7ef63442247c38ac975c4260abc1922f1015ead.
- Python syntax compilation passed in local checks.
- No real H.264 bitstream from the AQUOS sense10 has yet been captured and decoded. The H.264 decoder unit test uses a lightweight fake PyAV codec.
- APK installation, camera permission/preview, ADB USB streaming, Unity Capture, OBS, and other Windows camera clients remain untested on physical hardware.

### Known risks

- MediaCodec input plane layout is copied using the Image plane row/pixel strides. It must be checked on the AQUOS handset.
- AVC encoders differ in how they package CSD and encoded NAL units. The sender converts common 4-byte length-prefixed output to Annex-B, but the actual device bitstream must be captured and validated.
- When network/host backpressure fills the tiny queue, the sender waits for a new key frame. This deliberately trades occasional frame loss for bounded latency.
- Unity Capture is a DirectShow virtual camera, not a custom Media Foundation camera driver. Compatibility with each Windows camera client must be tested.
- Performance claims are intentionally withheld until real measurements exist.

## 2026-12-31 — Milestone 0.1: initial prototype

- Created the Android CameraX preview and loopback TCP server.
- Defined protocol v1 for JPEG frames.
- Implemented the first Python receiver, preview, and pyvirtualcam output.
- Added protocol unit tests and setup documentation.
- Initial Python test result: 10 passed.

## Next validation sequence

1. Install the CI-built APK on AQUOS sense10 and verify camera preview / camera switching.
2. Verify the MediaCodec encoder name, hardware/software status, dimensions, and sustained FPS using Android logs.
3. Confirm protocol v2 handshake and valid Annex-B SPS/PPS + IDR delivery over adb forward.
4. Confirm Windows PyAV decoding and preview.
5. Confirm Unity Capture appears as a camera device in OBS and a second Windows camera application.
6. Measure average and p95 latency, decoded FPS, USB bitrate, Windows Python CPU use, and handset temperature; tune bitrate/key-frame interval based on measured results.
