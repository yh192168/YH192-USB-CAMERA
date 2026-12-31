"""Incremental H.264 Annex-B decoder using PyAV/FFmpeg."""

from __future__ import annotations

from collections.abc import Iterator


class H264Decoder:
    """Decode arbitrary H.264 byte chunks into OpenCV-compatible BGR frames.

    The Android sender emits Annex-B NAL units. Codec configuration packets
    (SPS/PPS) are fed through the same parser as ordinary access units.
    """

    def __init__(self) -> None:
        try:
            import av
        except ImportError as exc:  # pragma: no cover - environment dependent
            raise RuntimeError(
                "H.264 mode requires PyAV. Install receiver/requirements.txt."
            ) from exc
        self._codec = av.CodecContext.create("h264", "r")
        self._closed = False

    def feed(self, data: bytes) -> Iterator:
        if self._closed:
            raise RuntimeError("decoder is already closed")
        if not data:
            return
        for packet in self._codec.parse(data):
            for frame in self._codec.decode(packet):
                yield frame.to_ndarray(format="bgr24")

    def flush(self) -> Iterator:
        if self._closed:
            return
        for packet in self._codec.parse(b""):
            for frame in self._codec.decode(packet):
                yield frame.to_ndarray(format="bgr24")
        for frame in self._codec.decode(None):
            yield frame.to_ndarray(format="bgr24")
        self._closed = True
