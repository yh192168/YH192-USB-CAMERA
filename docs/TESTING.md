# Test checklist

## Automated tests and CI

- [x] Python protocol/receiver tests pass in GitHub Actions: 21 passed (run [52915493272](https://github.com/yh192168/YH192-USB-CAMERA/actions/runs/52915493272)).
- [x] Python syntax compilation passes (python -m compileall -q receiver protocol tests).
- [x] Android Gradle debug APK build succeeds with H.264 session and camera-switch changes (run [52915349169](https://github.com/yh192168/YH192-USB-CAMERA/actions/runs/52915349169), artifact ID 18309705605).
- [ ] Verify the PowerShell launcher on Windows 11.

## Android build and AQUOS sense10

- [x] Android Gradle debug APK compiles in GitHub Actions with JDK 17 / SDK 36.
- [ ] Install the debug APK on AQUOS sense10 and launch successfully.
- [ ] Camera permission is requested and preview works.
- [ ] Switch rear/front camera repeatedly while the Windows TCP client remains connected.
- [x] Android source logs the selected AVC encoder and hardware/software classification on Android 10+; actual AQUOS sense10 classification remains pending device-log verification.
- [ ] Confirm actual encoded dimensions and stable 30fps behavior.
- [ ] Verify H.264 codec configuration contains SPS/PPS and the output contains valid Annex-B access units.
- [ ] Verify MediaCodec and TCP socket stop/restart cleanly after camera switch, app pause, and app restart.

## USB / ADB end-to-end

- [ ] adb devices reports the authorized phone.
- [ ] adb forward tcp:8765 tcp:8765 succeeds.
- [ ] Python receiver accepts the v2 handshake and reads frames.
- [ ] PyAV decodes SPS/PPS and IDR frames without errors.
- [ ] Preview orientation is correct for both rear and front cameras.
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
