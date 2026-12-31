from io import BytesIO
import struct

import pytest

from protocol.protocol import (
    FLAG_CODEC_CONFIG,
    FLAG_KEY_FRAME,
    FramePacket,
    MAX_FRAME_SIZE,
    ProtocolError,
    StreamConfig,
    VERSION_H264,
    VERSION_JPEG,
    encode_frame,
    encode_handshake,
    read_frame,
    read_handshake,
)


def test_v1_handshake_round_trip():
    config = StreamConfig(version=VERSION_JPEG, codec="jpeg")
    assert read_handshake(BytesIO(encode_handshake(config))) == config


def test_v2_handshake_round_trip():
    config = StreamConfig(version=VERSION_H264, codec="h264", width=1280, height=720, fps=30)
    assert read_handshake(BytesIO(encode_handshake(config))) == config


def test_handshake_rejects_bad_magic():
    with pytest.raises(ProtocolError, match="magic"):
        read_handshake(BytesIO(b"BADMAGIC" + struct.pack(">H", 1)))


def test_handshake_rejects_unknown_version():
    with pytest.raises(ProtocolError, match="version"):
        read_handshake(BytesIO(b"YH192CAM" + struct.pack(">H", 3)))


def test_v2_handshake_rejects_unknown_codec():
    data = b"YH192CAM" + struct.pack(">HBHHH", 2, 99, 1280, 720, 30)
    with pytest.raises(ProtocolError, match="codec"):
        read_handshake(BytesIO(data))


def test_v2_handshake_rejects_odd_dimensions():
    data = b"YH192CAM" + struct.pack(">HBHHH", 2, 1, 1279, 720, 30)
    with pytest.raises(ProtocolError, match="dimensions"):
        read_handshake(BytesIO(data))


def test_v1_frame_round_trip():
    original = FramePacket(payload=b"\xff\xd8sample-jpeg\xff\xd9", rotation=90)
    assert read_frame(BytesIO(encode_frame(original, VERSION_JPEG)), VERSION_JPEG) == original


def test_v2_frame_round_trip_with_pts_and_flags():
    original = FramePacket(payload=b"\x00\x00\x00\x01\x65sample-h264", rotation=270,
                           pts_us=123456789, flags=FLAG_KEY_FRAME | FLAG_CODEC_CONFIG)
    assert read_frame(BytesIO(encode_frame(original, VERSION_H264)), VERSION_H264) == original


def test_frame_rejects_empty_payload():
    with pytest.raises(ProtocolError, match="empty"):
        read_frame(BytesIO(struct.pack(">IQHH", 0, 1, 0, 0)), VERSION_H264)


def test_frame_rejects_invalid_rotation():
    with pytest.raises(ProtocolError, match="rotation"):
        read_frame(BytesIO(struct.pack(">IQHH", 1, 1, 45, 0) + b"x"), VERSION_H264)


def test_frame_rejects_oversized_payload_before_reading_body():
    with pytest.raises(ProtocolError, match="exceeds limit"):
        read_frame(BytesIO(struct.pack(">IQHH", MAX_FRAME_SIZE + 1, 0, 0, 0)), VERSION_H264)


def test_frame_rejects_truncated_payload():
    with pytest.raises(EOFError, match="expected"):
        read_frame(BytesIO(struct.pack(">IQHH", 3, 1, 0, 0) + b"ab"), VERSION_H264)


def test_encoder_rejects_bad_rotation():
    with pytest.raises(ValueError, match="rotation"):
        encode_frame(FramePacket(payload=b"jpg", rotation=1))


def test_v1_rejects_v2_metadata():
    with pytest.raises(ValueError, match="does not carry"):
        encode_frame(FramePacket(payload=b"jpg", pts_us=5), VERSION_JPEG)


def test_decode_jpeg_applies_rotation():
    import cv2
    import numpy as np

    from receiver.receiver import decode_jpeg

    source = np.zeros((4, 8, 3), dtype=np.uint8)
    ok, encoded = cv2.imencode(".jpg", source)
    assert ok
    decoded = decode_jpeg(FramePacket(payload=encoded.tobytes(), rotation=90))
    assert decoded.shape == (8, 4, 3)


def test_h264_decoder_uses_incremental_parser(monkeypatch):
    import sys
    from types import SimpleNamespace

    from receiver.h264 import H264Decoder

    class FakeFrame:
        def to_ndarray(self, format):
            return format

    class FakeCodec:
        def parse(self, data):
            return [data] if data else []

        def decode(self, packet):
            return [FakeFrame()] if packet is not None else []

    fake_av = SimpleNamespace(CodecContext=SimpleNamespace(create=lambda name, mode: FakeCodec()))
    monkeypatch.setitem(sys.modules, "av", fake_av)
    decoder = H264Decoder()
    assert list(decoder.feed(b"annex-b-chunk")) == ["bgr24"]
    assert list(decoder.flush()) == []



def test_v2_frame_rejects_unknown_flags():
    unknown_flag = 0x8000
    with pytest.raises(ProtocolError, match="unsupported flag"):
        read_frame(
            BytesIO(struct.pack(">IQHH", 1, 1, 0, unknown_flag) + b"x"),
            VERSION_H264,
        )


def test_v2_encoder_rejects_unknown_flags():
    with pytest.raises(ValueError, match="unsupported flag"):
        encode_frame(FramePacket(payload=b"x", flags=0x8000), VERSION_H264)


def test_v2_encoder_rejects_timestamp_overflow():
    with pytest.raises(ValueError, match="uint64"):
        encode_frame(FramePacket(payload=b"x", pts_us=0x1_0000_0000_0000_0000), VERSION_H264)


def test_h264_receiver_flushes_on_clean_eof(monkeypatch):
    import receiver.receiver as receiver_module

    class FakeDecoder:
        def __init__(self):
            self.was_flushed = False
            self.was_closed = False

        def feed(self, payload):
            return iter(())

        def flush(self):
            self.was_flushed = True
            return iter(("last-frame",))

        def close(self):
            self.was_closed = True

    fake = FakeDecoder()
    monkeypatch.setattr(receiver_module, "H264Decoder", lambda: fake)
    monkeypatch.setattr(receiver_module, "apply_rotation", lambda frame, rotation: (frame, rotation))

    stream = BytesIO(encode_frame(FramePacket(payload=b"encoded"), VERSION_H264))
    config = StreamConfig(version=VERSION_H264, codec="h264", width=1280, height=720, fps=30)
    assert list(receiver_module.iter_decoded_frames(stream, config)) == [("last-frame", 0)]
    assert fake.was_flushed
    assert fake.was_closed


def test_h264_receiver_early_close_does_not_flush_in_finally(monkeypatch):
    import receiver.receiver as receiver_module

    class FakeDecoder:
        def __init__(self):
            self.was_closed = False

        def feed(self, payload):
            yield "live-frame"

        def flush(self):
            raise AssertionError("flush must not yield from generator teardown")

        def close(self):
            self.was_closed = True

    fake = FakeDecoder()
    monkeypatch.setattr(receiver_module, "H264Decoder", lambda: fake)
    monkeypatch.setattr(receiver_module, "apply_rotation", lambda frame, rotation: frame)

    stream = BytesIO(encode_frame(FramePacket(payload=b"encoded"), VERSION_H264))
    config = StreamConfig(version=VERSION_H264, codec="h264", width=1280, height=720, fps=30)
    frames = receiver_module.iter_decoded_frames(stream, config)
    assert next(frames) == "live-frame"
    frames.close()
    assert fake.was_closed


def test_v2_frame_rejects_unknown_flags():
    unknown_flag = 0x8000
    with pytest.raises(ProtocolError, match="unsupported flag"):
        read_frame(
            BytesIO(struct.pack(">IQHH", 1, 1, 0, unknown_flag) + b"x"),
            VERSION_H264,
        )


def test_v2_encoder_rejects_unknown_flags():
    with pytest.raises(ValueError, match="unsupported flag"):
        encode_frame(FramePacket(payload=b"x", flags=0x8000), VERSION_H264)


def test_v2_encoder_rejects_timestamp_overflow():
    with pytest.raises(ValueError, match="uint64"):
        encode_frame(FramePacket(payload=b"x", pts_us=0x1_0000_0000_0000_0000), VERSION_H264)


def test_h264_receiver_flushes_on_clean_eof(monkeypatch):
    import receiver.receiver as receiver_module

    class FakeDecoder:
        def __init__(self):
            self.was_flushed = False
            self.was_closed = False

        def feed(self, payload):
            return iter(())

        def flush(self):
            self.was_flushed = True
            return iter(("last-frame",))

        def close(self):
            self.was_closed = True

    fake = FakeDecoder()
    monkeypatch.setattr(receiver_module, "H264Decoder", lambda: fake)
    monkeypatch.setattr(receiver_module, "apply_rotation", lambda frame, rotation: (frame, rotation))

    stream = BytesIO(encode_frame(FramePacket(payload=b"encoded"), VERSION_H264))
    config = StreamConfig(version=VERSION_H264, codec="h264", width=1280, height=720, fps=30)
    assert list(receiver_module.iter_decoded_frames(stream, config)) == [("last-frame", 0)]
    assert fake.was_flushed
    assert fake.was_closed


def test_h264_receiver_early_close_does_not_flush_in_finally(monkeypatch):
    import receiver.receiver as receiver_module

    class FakeDecoder:
        def __init__(self):
            self.was_closed = False

        def feed(self, payload):
            yield "live-frame"

        def flush(self):
            raise AssertionError("flush must not yield from generator teardown")

        def close(self):
            self.was_closed = True

    fake = FakeDecoder()
    monkeypatch.setattr(receiver_module, "H264Decoder", lambda: fake)
    monkeypatch.setattr(receiver_module, "apply_rotation", lambda frame, rotation: frame)

    stream = BytesIO(encode_frame(FramePacket(payload=b"encoded"), VERSION_H264))
    config = StreamConfig(version=VERSION_H264, codec="h264", width=1280, height=720, fps=30)
    frames = receiver_module.iter_decoded_frames(stream, config)
    assert next(frames) == "live-frame"
    frames.close()
    assert fake.was_closed
