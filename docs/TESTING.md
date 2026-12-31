# Test checklist

## Automated tests and CI

- [x] Python protocol tests pass in GitHub Actions (16 tests).
- [x] Python syntax compilation passes (python -m compileall -q receiver protocol tests).
- [x] GitHub Actions Python test workflow passes.
- [x] GitHub Actions Android debug APK build succeeds; artifact ID 18307818769.
- [ ] Rebuild Android APK from the latest documentation/launcher-only commit (Android source is unchanged from the successful build).

## Android build and AQUOS sense10

- [x] Android Gradle debug APK compiles in GitHub Actions with JDK 17 / SDK 36.
- [ ] Install the debug APK on AQUOS sense10 and launch successfully.
- [ ] Camera permission is requested and preview works.
- [ ] Switching rear/front camera works.
- [ ] Android logs report an AVC encoder, 1280x720 (or negotiated dimensions), and no repeated encoder errors.
- [ ] H.264 codec configuration includes SPS/PPS; output contains valid Annex-B access units.
- [ ] Start/stop releases the MediaCodec encoder and TCP port cleanly.

## USB / ADB end-to-end

- [ ] adb devices reports the authorized phone.
- [ ] adb forward tcp:8765 tcp:8765 succeeds.
- [ ] Python receiver accepts the v2 handshake and reads frames.
- [ ] PyAV decodes SPS/PPS and IDR frames without errors.
- [ ] Preview orientation is correct.
- [ ] Disconnect/reconnect recovers at the next key frame without restarting the app.
- [ ] Sustained 30 fps for at least 10 minutes without thermal throttling or unbounded latency.

## Virtual camera / OBS

- [ ] Unity Capture device is visible to Windows.
- [ ] pyvirtualcam opens the Unity Capture backend.
- [ ] OBS can capture the Unity Capture input.
- [ ] A second supported Windows camera client can enumerate and open the device when OBS is closed.

## Performance measurements (record actual values; do not estimate)

- Phone / Android version:
- Selected MediaCodec encoder name (hardware / software):
- Actual encoded resolution:
- Sustained encoded / decoded FPS:
- Mean end-to-end latency:
- p95 end-to-end latency:
- Average H.264 bitrate:
- Windows Python process CPU use:
- Phone battery / temperature change:
- Reconnect recovery time:
