"""Versioned wire protocol for YH192 USB Camera.

v1: JPEG frames (kept for compatibility).
v2: H.264 access units / codec configuration packets.
All integers are unsigned and big-endian.
"""

from __future__ import annotations

from dataclasses import dataclass
import struct
from typing import BinaryIO, Literal

MAGIC = b"YH192CAM"
VERSION_JPEG = 1
VERSION_H264 = 2
VERSION = VERSION_H264
MAX_FRAME_SIZE = 16 * 1024 * 1024

CODEC_JPEG = 0
CODEC_H264 = 1

FLAG_KEY_FRAME = 0x0001
FLAG_CODEC_CONFIG = 0x0002
FLAG_END_OF_STREAM = 0x0004
_KNOWN_FLAGS = FLAG_KEY_FRAME | FLAG_CODEC_CONFIG | FLAG_END_OF_STREAM
_ALLOWED_ROTATIONS = frozenset((0, 90, 180, 270))
_HANDSHAKE_V1 = struct.Struct(">8sH")
_HANDSHAKE_V2 = struct.Struct(">8sHBHHH")
_FRAME_V1 = struct.Struct(">IH")
_FRAME_V2 = struct.Struct(">IQHH")


class ProtocolError(Exception):
    """Raised when the incoming byte stream violates the protocol."""


@dataclass(frozen=True, slots=True)
class StreamConfig:
    version: int
    codec: Literal["jpeg", "h264"]
    width: int = 0
    height: int = 0
    fps: int = 0


@dataclass(frozen=True, slots=True)
class FramePacket:
    payload: bytes
    rotation: int = 0
    pts_us: int = 0
    flags: int = 0

    @property
    def jpeg(self) -> bytes:
        """Compatibility alias for v1 callers."""
        return self.payload


def read_exact(stream: BinaryIO, size: int) -> bytes:
    """Read exactly *size* bytes or raise EOFError on a truncated stream."""
    if size < 0:
        raise ValueError("size must not be negative")
    chunks: list[bytes] = []
    remaining = size
    while remaining:
        chunk = stream.read(remaining)
        if not chunk:
            raise EOFError(f"stream ended with {remaining} byte(s) still expected")
        chunks.append(chunk)
        remaining -= len(chunk)
    return b"".join(chunks)


def encode_handshake(config: StreamConfig) -> bytes:
    if config.version == VERSION_JPEG:
        if config.codec != "jpeg":
            raise ValueError("protocol v1 only supports JPEG")
        return _HANDSHAKE_V1.pack(MAGIC, VERSION_JPEG)
    if config.version != VERSION_H264:
        raise ValueError(f"unsupported protocol version: {config.version}")
    if config.codec != "h264":
        raise ValueError("protocol v2 currently supports H.264 only")
    if not (0 < config.width <= 65535 and 0 < config.height <= 65535):
        raise ValueError("width and height must be in 1..65535")
    if config.width % 2 or config.height % 2:
        raise ValueError("H.264 YUV 4:2:0 dimensions must be even")
    if not (1 <= config.fps <= 240):
        raise ValueError("fps must be in 1..240")
    return _HANDSHAKE_V2.pack(
        MAGIC, VERSION_H264, CODEC_H264, config.width, config.height, config.fps
    )


def read_handshake(stream: BinaryIO) -> StreamConfig:
    magic, version = _HANDSHAKE_V1.unpack(read_exact(stream, _HANDSHAKE_V1.size))
    if magic != MAGIC:
        raise ProtocolError(f"invalid stream magic: {magic!r}")
    if version == VERSION_JPEG:
        return StreamConfig(version=VERSION_JPEG, codec="jpeg")
    if version != VERSION_H264:
        raise ProtocolError(f"unsupported protocol version {version}")

    codec_id, width, height, fps = struct.unpack(">BHHH", read_exact(stream, 7))
    if codec_id != CODEC_H264:
        raise ProtocolError(f"unsupported codec id: {codec_id}")
    if width == 0 or height == 0 or width % 2 or height % 2:
        raise ProtocolError(f"invalid H.264 dimensions: {width}x{height}")
    if fps == 0 or fps > 240:
        raise ProtocolError(f"invalid frame rate: {fps}")
    return StreamConfig(version=VERSION_H264, codec="h264", width=width, height=height, fps=fps)


def encode_frame(packet: FramePacket, version: int = VERSION_H264) -> bytes:
    if not packet.payload:
        raise ValueError("frame payload must not be empty")
    if len(packet.payload) > MAX_FRAME_SIZE:
        raise ValueError(f"frame payload exceeds {MAX_FRAME_SIZE} bytes")
    if packet.rotation not in _ALLOWED_ROTATIONS:
        raise ValueError(f"rotation must be one of {sorted(_ALLOWED_ROTATIONS)}")
    if version == VERSION_JPEG:
        if packet.flags or packet.pts_us:
            raise ValueError("protocol v1 does not carry flags or timestamps")
        header = _FRAME_V1.pack(len(packet.payload), packet.rotation)
    elif version == VERSION_H264:
        if packet.pts_us < 0 or packet.pts_us > 0xFFFFFFFFFFFFFFFF:
            raise ValueError("pts_us must fit in uint64")
        if packet.flags < 0 or packet.flags > 0xFFFF:
            raise ValueError("flags must fit in uint16")
        if packet.flags & ~_KNOWN_FLAGS:
            raise ValueError(f"unsupported flag bits: 0x{packet.flags & ~_KNOWN_FLAGS:04x}")
        header = _FRAME_V2.pack(len(packet.payload), packet.pts_us, packet.rotation, packet.flags)
    else:
        raise ValueError(f"unsupported protocol version: {version}")
    return header + packet.payload


def read_frame(stream: BinaryIO, version: int = VERSION_H264) -> FramePacket:
    if version == VERSION_JPEG:
        length, rotation = _FRAME_V1.unpack(read_exact(stream, _FRAME_V1.size))
        pts_us, flags = 0, 0
    elif version == VERSION_H264:
        length, pts_us, rotation, flags = _FRAME_V2.unpack(read_exact(stream, _FRAME_V2.size))
    else:
        raise ProtocolError(f"unsupported protocol version: {version}")
    if length == 0:
        raise ProtocolError("received an empty frame")
    if length > MAX_FRAME_SIZE:
        raise ProtocolError(f"frame length {length} exceeds limit {MAX_FRAME_SIZE}")
    if rotation not in _ALLOWED_ROTATIONS:
        raise ProtocolError(f"unsupported rotation value: {rotation}")
    if flags & ~_KNOWN_FLAGS:
        raise ProtocolError(f"unsupported flag bits: 0x{flags & ~_KNOWN_FLAGS:04x}")
    return FramePacket(payload=read_exact(stream, length), rotation=rotation, pts_us=pts_us, flags=flags)
