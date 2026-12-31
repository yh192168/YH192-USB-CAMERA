# YH192 USB Camera

An Android camera for Windows 11 over USB/ADB. The Android app uses CameraX to capture YUV frames and Android MediaCodec to encode H.264. Windows receives the stream with Python, decodes it with PyAV/FFmpeg, and can publish frames through pyvirtualcam + Unity Capture for OBS and other camera applications.

> Status: H.264 source implementation is in progress. Python protocol tests pass. The Android APK, AQUOS sense10 encoder behavior, USB end-to-end path, Unity Capture, and OBS still require real-device validation.

## Architecture

```text
AQUOS sense10                         Windows 11
CameraX YUV -> MediaCodec H.264 --USB/ADB--> Python receiver -> PyAV decode
                                             |-> preview
                                             `-> pyvirtualcam -> Unity Capture -> OBS/apps
```

## Requirements

- Android 8+ phone with CameraX-compatible camera and H.264 MediaCodec encoder.
- Windows 11 x64, Python 3.10+, Android SDK Platform-Tools (`adb`).
- For virtual camera: Unity Capture driver and Python package `pyvirtualcam`.

## Build Android app

Open `android/` in Android Studio with JDK 17 and Android SDK 36. Build/run the `app` configuration and grant camera permission. The app currently runs in the foreground.

## Run Windows receiver

```powershell
py -3 -m venv .venv
.\.venv\Scripts\Activate.ps1
pip install -r receiver\requirements.txt
adb devices
adb forward tcp:8765 tcp:8765
```

Tap **Start USB stream** on the phone, then run one of:

```powershell
python receiver\receiver.py --mode preview
python receiver\receiver.py --mode virtual-camera --backend unitycapture
python receiver\receiver.py --mode both --backend unitycapture
```

Install the Unity Capture driver separately before virtual-camera mode. Keep the Python receiver running while another application uses the virtual camera.

## Protocol and tests

Protocol v2 carries H.264 Annex-B packets with timestamps, orientation, and key-frame/configuration flags. Protocol v1 JPEG input remains supported. See `protocol/PROTOCOL.md`.

```powershell
pip install -r receiver\requirements-dev.txt
python -m pytest -q
```

## Current validation status

- [x] Python protocol and receiver tests.
- [x] Python syntax compilation.
- [ ] Android debug APK build.
- [ ] AQUOS sense10 MediaCodec bitstream validation.
- [ ] ADB/USB live preview.
- [ ] Unity Capture and OBS camera selection.
- [ ] Measured FPS, bitrate, CPU, latency, and thermal behavior.

See `docs/DEVELOPMENT_LOG.md` and `docs/TESTING.md` for detailed status. The local environment used to prepare this version could not run Windows, Android Studio, or the physical phone, so those items are not claimed as verified.