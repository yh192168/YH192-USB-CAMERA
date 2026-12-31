# YH192 USB Camera

A USB-connected Android camera for Windows 11. The Android client captures CameraX YUV frames and encodes H.264 using Android MediaCodec. The encoded stream is carried over a loopback TCP socket exposed to Windows through Android Debug Bridge (ADB) USB port forwarding. A Python receiver decodes the stream with PyAV/FFmpeg and can show a preview or publish it through a Windows virtual camera.

> **Status: Level 6 source implementation reached; end-to-end hardware validation pending.** Protocol v2, the Android MediaCodec encoder path, the Python receiver, and virtual-camera output integration are implemented. Python CI passes and the Android debug APK compiles in GitHub Actions. AQUOS sense10 encoder behavior, ADB transfer, Unity Capture/OBS, and actual performance measurements still require target-device testing.

## Architecture

~~~text
AQUOS sense10                                Windows 11
CameraX YUV -> MediaCodec H.264 --USB/ADB--> Python TCP receiver -> PyAV/FFmpeg
                                                              |
                                         +--------------------+------------------+
                                         |                                       |
                                      Preview                            pyvirtualcam
                                                                                  |
                                                                            Unity Capture
                                                                                  |
                                                                           OBS / apps
~~~

## Design

- **CameraX:** native Android capture pipeline with front/rear camera switching. Switching cameras keeps the existing TCP session open; the encoder and H.264 codec configuration are reinitialized.
- **MediaCodec H.264:** prefers a hardware-accelerated AVC encoder when the phone reports one supporting flexible YUV 4:2:0 input. Requests low encoder latency and disables B-frames where supported.
- **Frame-rate control:** camera frames are throttled to the configured 30 fps before encoding.
- **Protocol v2:** codec, dimensions, frame rate, PTS timestamps, rotation, key-frame and codec-configuration flags. Protocol v1 JPEG remains supported.
- **ADB port forwarding:** no custom USB driver is needed for the initial USB transport.
- **Bounded sender queue:** limits latency; after a dropped inter-frame packet, resumes at the next key frame. SPS/PPS configuration packets are retained and sent before the first IDR frame, including when the PC connects before encoder initialization completes.
- **Windows receiver:** PyAV/FFmpeg incremental H.264 decoding; safe decoder flush on normal disconnect and safe close on early exit.
- **Virtual camera:** pyvirtualcam + Unity Capture exposes a DirectShow camera to OBS and other compatible desktop apps. This is not a custom Media Foundation camera driver.

## Requirements

- Android 8.0 / API 26 or later, a data-capable USB cable, USB debugging enabled and authorized.
- Windows 11 x64, Python 3.10+, Android SDK Platform-Tools (adb).
- For virtual-camera mode, install the [Unity Capture DirectShow filter](https://github.com/schellingb/UnityCapture). Its Install.bat registers the camera; administrator rights may be required.
- PyAV/FFmpeg, OpenCV, NumPy and pyvirtualcam are installed through `receiver/requirements.txt`.

## Android build

Open the `android/` directory in Android Studio with JDK 17 and Android SDK 36. Sync Gradle, connect the phone, authorize USB debugging, run the app configuration, and grant camera permission. The app currently runs in the foreground.

The project uses Android Gradle Plugin 8.13.2, Kotlin 2.2.20, CameraX 1.6.2, compile SDK 36, and Gradle 8.13. GitHub Actions compiles the debug APK and publishes it as a workflow artifact. See the latest successful run:
[Android debug build](https://github.com/yh192168/YH192-USB-CAMERA/actions).

## Windows setup

The PowerShell launcher creates a virtual environment, installs dependencies, checks the ADB connection, forwards the USB port, and starts the receiver.

~~~powershell
# Default: virtual camera for OBS/other apps
powershell -ExecutionPolicy Bypass -File ./scripts/run-windows.ps1

# Preview window only
powershell -ExecutionPolicy Bypass -File ./scripts/run-windows.ps1 -Mode preview

# Virtual camera plus local preview
powershell -ExecutionPolicy Bypass -File ./scripts/run-windows.ps1 -Mode both
~~~

Before running the launcher, open the Android app, grant camera permission, and tap **Start USB stream**. Connect with a data-capable USB cable and accept the USB debugging authorization prompt. Keep the receiver running while OBS or another app uses the virtual camera.

When multiple Android devices are connected, choose the intended one explicitly:

~~~powershell
powershell -ExecutionPolicy Bypass -File ./scripts/run-windows.ps1 -DeviceSerial YOUR_DEVICE_SERIAL
~~~

Manual setup is also supported:

~~~powershell
py -3 -m venv .venv
./.venv/Scripts/Activate.ps1
python -m pip install -r receiver/requirements.txt
adb devices
adb forward tcp:8765 tcp:8765
~~~

Then run one of:

~~~powershell
python receiver/receiver.py --mode preview
python receiver/receiver.py --mode virtual-camera --backend unitycapture
python receiver/receiver.py --mode both --backend unitycapture
~~~

Select the Unity Capture device in OBS. The receiver automatically retries the USB connection every 2 seconds if the phone disconnects or the Android stream is restarted. Press Esc to exit preview mode, or Ctrl+C to stop the receiver. To disable automatic retries, pass `--no-reconnect`; to change the retry interval, pass `--reconnect-delay 5`.

## Protocol and tests

See [protocol/PROTOCOL.md](protocol/PROTOCOL.md) for the complete wire format. Run tests:

~~~powershell
python -m pip install -r receiver/requirements-dev.txt
python -m pytest -q
python -m compileall -q receiver protocol tests
~~~

## Validation status

- [x] Python protocol/receiver tests pass in GitHub Actions (21 tests).
- [x] Python syntax compilation.
- [x] Android debug APK compiles in GitHub Actions, including the H.264 stream lifecycle and camera-switch changes from the latest verified build.
- [x] Level 6 source implementation: Android MediaCodec H.264 + protocol v2 + incremental PyAV decode + bounded key-frame recovery.
- [ ] Verify the latest PowerShell launcher on Windows 11.
- [ ] Install APK on AQUOS sense10 and verify camera preview and camera switching.
- [ ] Validate AQUOS sense10 MediaCodec encoder selection and actual Annex-B bitstream.
- [ ] Verify USB/ADB live transfer and Windows preview.
- [ ] Verify Unity Capture device and OBS selection.
- [ ] Measure actual FPS, bitrate, CPU use, p95 latency and phone thermal behavior.

The GitHub Actions build verifies compilation, not camera operation. The Android app has not yet been tested on the physical AQUOS sense10, and no measured performance result is claimed. See [docs/MILESTONES.md](docs/MILESTONES.md), [docs/DEVELOPMENT_LOG.md](docs/DEVELOPMENT_LOG.md), and [docs/TESTING.md](docs/TESTING.md).
