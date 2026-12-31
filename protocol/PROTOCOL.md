# YH192 USB Camera wire protocol

Transport is one reliable TCP connection. On the first USB implementation, Windows connects to 127.0.0.1:8765; adb forward tcp:8765 tcp:8765 carries that connection to the Android app's loopback listener. All integers are unsigned and big-endian.

## Common handshake prefix

| Field | Size | Value |
|---|---:|---|
| Magic | 8 bytes | ASCII YH192CAM |
| Version | 2 bytes | 1 or 2 |

## Version 1: JPEG compatibility

Handshake is only the 10-byte common prefix. Each frame is:

| Field | Size | Description |
|---|---:|---|
| JPEG length | 4 bytes | 1..16,777,216 |
| Rotation | 2 bytes | Clockwise degrees: 0, 90, 180, 270 |
| JPEG payload | N bytes | One complete JPEG image |

## Version 2: H.264

The handshake appends these fields to the common prefix, for a total size of 17 bytes:

| Field | Size | Value |
|---|---:|---|
| Codec ID | 1 byte | 1 = H.264/AVC |
| Width | 2 bytes | Encoded frame width; must be even |
| Height | 2 bytes | Encoded frame height; must be even |
| Frame rate | 2 bytes | Nominal frames per second, 1..240 |

Each version 2 packet is:

| Field | Size | Description |
|---|---:|---|
| Payload length | 4 bytes | 1..16,777,216 |
| PTS | 8 bytes | Presentation timestamp in microseconds |
| Rotation | 2 bytes | Clockwise degrees: 0, 90, 180, 270 |
| Flags | 2 bytes | Bit field described below |
| Payload | N bytes | H.264 Annex-B byte-stream data |

Flags:

- 0x0001: key frame / random-access frame.
- 0x0002: codec configuration (SPS/PPS). Sent before frames and cached for reconnects.
- 0x0004: end of stream (reserved for future use).

The Android sender converts length-prefixed AVC NAL units to Annex-B start-code form where required. The receiver parses the incremental byte stream with FFmpeg/PyAV. A receiver must read the full header and payload before decoding, validate rotation and payload length, and reject unsupported versions/codecs.

## Latency and recovery behavior

The Android sender uses a small bounded queue. If it must drop an arbitrary inter-frame packet under backpressure, it discards subsequent dependent frames until the next key frame rather than sending a broken prediction chain. A new client receives cached codec configuration and starts at the next key frame. The encoder requests periodic key frames at a two-second interval.

## Versioning

Breaking changes require a new protocol version. Additive metadata must be introduced in a new versioned handshake rather than silently changing an existing frame header.
