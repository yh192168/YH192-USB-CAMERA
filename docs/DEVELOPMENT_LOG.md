# Development log

## 2026-12-31 — Milestone 0.2: H.264 transport and receiver

### Implemented

- Replaced Android JPEG software encoding with platform MediaCodec H.264 encoding from CameraX YUV_420_888 planes via getInputImage().
- Prefer a hardware-accelerated AVC encoder when the device reports one that supports flexible YUV 4:2:0 input; request zero encoder latency and disable B-frames where supported.
- Added protocol v2: H.264 codec ID, dimensions, nominal FPS, PTS, rotation, and key-frame/codec-config flags.
- Kept protocol v1 JPEG parsing for backwards compatibility.
- Added Android Annex-B normalization for common length-prefixed AVC NAL units.
- Added Windows PyAV/FFmpeg decoding and kept preview/virtual-camera output shared for JPEG and H.264 sources.
- Added bounded frame buffering and key-frame recovery after backpressure to prevent an invalid P-frame chain from being forwarded indefinitely.
- Avoid encoding when the phone-side USB stream is stopped, reducing idle CPU use and heat.
- Added Android build CI workflow (separate from Python tests).

### Tests

- python -m pytest -q: 16 passed.
- python -m compileall -q receiver protocol tests: passed.
- H.264 decoding was not executed in this container because PyAV is not installed and package downloads are unavailable.
- Android Gradle build was not run: Android SDK/Gradle are not installed in this environment.
- AQUOS sense10, USB/ADB end-to-end, Windows virtual camera, and OBS hardware tests remain pending.

### Known risks

- MediaCodec input plane layout is copied using the Image plane row/pixel strides. It must be checked on the AQUOS handset.
- AVC encoders differ in how they package CSD and encoded NAL units. The sender converts common 4-byte length-prefixed output to Annex-B, but the actual device bitstream must be captured and validated.
- When network/host backpressure fills the tiny queue, the sender waits for a new key frame. This deliberately trades occasional frame loss for bounded latency.
- Unity Capture is a DirectShow virtual camera, not a custom Media Foundation camera driver.

## 2026-12-31 — Milestone 0.1: initial prototype

- Created the Android CameraX preview and loopback TCP server.
- Defined protocol v1 for JPEG frames.
- Implemented the first Python receiver, preview, and pyvirtualcam output.
- Added protocol unit tests and setup documentation.
- Initial Python test result: 10 passed.

## Next validation sequence

1. Confirm GitHub Actions Android build succeeds.
2. Install the APK on AQUOS sense10 and verify camera preview / camera switching.
3. Verify the MediaCodec encoder name, dimensions, and sustained FPS using Android logs.
4. Confirm protocol v2 handshake and valid Annex-B SPS/PPS + IDR delivery over adb forward.
5. Confirm Windows PyAV decoding and preview.
6. Confirm Unity Capture appears as a camera device in OBS and a second Windows application.
7. Measure average and p95 latency, decoded FPS, USB bitrate, CPU use, and handset temperature; tune bitrate/key-frame interval based on measured results.
