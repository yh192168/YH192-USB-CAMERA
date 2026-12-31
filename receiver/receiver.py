"""Windows receiver for YH192 USB Camera (protocol v1 JPEG and v2 H.264)."""

from __future__ import annotations

import argparse
import socket
import sys
import time
from itertools import chain
from pathlib import Path
from typing import BinaryIO, Iterator

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from protocol.protocol import (  # noqa: E402
    FramePacket,
    ProtocolError,
    StreamConfig,
    VERSION_H264,
    read_frame,
    read_handshake,
)
from receiver.h264 import H264Decoder  # noqa: E402

DEFAULT_HOST = "127.0.0.1"
DEFAULT_PORT = 8765


def apply_rotation(frame, rotation: int):
    import cv2

    if rotation == 90:
        return cv2.rotate(frame, cv2.ROTATE_90_CLOCKWISE)
    if rotation == 180:
        return cv2.rotate(frame, cv2.ROTATE_180)
    if rotation == 270:
        return cv2.rotate(frame, cv2.ROTATE_90_COUNTERCLOCKWISE)
    return frame


def decode_jpeg(packet: FramePacket):
    try:
        import cv2
        import numpy as np
    except ImportError as exc:  # pragma: no cover - depends on local environment
        raise RuntimeError(
            "OpenCV and NumPy are required. Install receiver/requirements.txt"
        ) from exc

    encoded = np.frombuffer(packet.payload, dtype=np.uint8)
    frame = cv2.imdecode(encoded, cv2.IMREAD_COLOR)
    if frame is None:
        raise ValueError("received data is not a decodable JPEG image")
    return apply_rotation(frame, packet.rotation)


def connect(host: str, port: int, timeout: float) -> tuple[socket.socket, BinaryIO, StreamConfig]:
    sock = socket.create_connection((host, port), timeout=timeout)
    sock.settimeout(20.0)
    stream = sock.makefile("rb")
    try:
        config = read_handshake(stream)
    except Exception:
        stream.close()
        sock.close()
        raise
    print(
        f"Connected to YH192 USB Camera protocol v{config.version} "
        f"({config.codec}) at {host}:{port}"
    )
    if config.codec == "h264":
        print(f"Stream: {config.width}x{config.height} @ {config.fps} fps")
    return sock, stream, config


def iter_decoded_frames(stream: BinaryIO, config: StreamConfig) -> Iterator:
    """Read protocol packets and yield display-ready BGR frames.

    EOF is treated as a normal disconnect so the decoder can emit any delayed
    frames. The decoder is closed without yielding during early generator close
    (for example, when the user presses Esc).
    """
    if config.codec == "jpeg":
        while True:
            yield decode_jpeg(read_frame(stream, version=config.version))

    decoder = H264Decoder()
    last_rotation = 0
    try:
        while True:
            packet = read_frame(stream, version=VERSION_H264)
            last_rotation = packet.rotation
            for frame in decoder.feed(packet.payload):
                yield apply_rotation(frame, last_rotation)
    except EOFError:
        for frame in decoder.flush():
            yield apply_rotation(frame, last_rotation)
    finally:
        decoder.close()


def run_preview(frames: Iterator, show_window: bool) -> bool:
    """Show decoded frames; return True only when the user presses Esc."""
    import cv2

    count = 0
    started = time.monotonic()
    user_requested_stop = False
    try:
        for frame in frames:
            count += 1
            if show_window:
                cv2.imshow("YH192 USB Camera - Esc to quit", frame)
                if cv2.waitKey(1) & 0xFF == 27:
                    user_requested_stop = True
                    break
            if count % 120 == 0:
                elapsed = max(time.monotonic() - started, 0.001)
                print(f"Receiving: {count / elapsed:.1f} fps", end="\\r", flush=True)
    finally:
        if show_window:
            cv2.destroyAllWindows()
    return user_requested_stop


def run_virtual_camera(frames: Iterator, args: argparse.Namespace, config: StreamConfig, show_window: bool) -> bool:
    try:
        import cv2
        import pyvirtualcam
    except ImportError as exc:  # pragma: no cover - depends on local environment
        raise RuntimeError(
            "Virtual-camera mode needs pyvirtualcam. Install receiver/requirements.txt "
            "and the Unity Capture driver."
        ) from exc

    iterator = iter(frames)
    try:
        first = next(iterator)
    except StopIteration:
        raise RuntimeError("phone closed the stream before sending its first frame") from None

    height, width = first.shape[:2]
    output_fps = args.fps if args.fps is not None else (config.fps or 30.0)
    device_kwargs = {"device": args.device} if args.device else {}
    user_requested_stop = False
    try:
        with pyvirtualcam.Camera(
            width=width,
            height=height,
            fps=output_fps,
            fmt=pyvirtualcam.PixelFormat.RGB,
            backend=args.backend,
            **device_kwargs,
        ) as camera:
            print(f"Virtual camera active: {camera.device} ({width}x{height} @ {output_fps:g} fps)")
            for index, frame in enumerate(chain((first,), iterator)):
                if frame.shape[:2] != (height, width):
                    frame = cv2.resize(frame, (width, height), interpolation=cv2.INTER_AREA)
                rgb = cv2.cvtColor(frame, cv2.COLOR_BGR2RGB)
                camera.send(rgb)
                camera.sleep_until_next_frame()
                if show_window:
                    cv2.imshow("YH192 USB Camera - Esc to quit", frame)
                    if cv2.waitKey(1) & 0xFF == 27:
                        user_requested_stop = True
                        break
                if (index + 1) % 120 == 0:
                    print(f"Virtual camera frames: {index + 1}", end="\\r", flush=True)
    finally:
        if show_window:
            cv2.destroyAllWindows()
    return user_requested_stop


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Receive the YH192 Android camera over USB/ADB.")
    parser.add_argument("--host", default=DEFAULT_HOST, help=f"ADB-forwarded host (default: {DEFAULT_HOST})")
    parser.add_argument("--port", type=int, default=DEFAULT_PORT, help=f"ADB-forwarded port (default: {DEFAULT_PORT})")
    parser.add_argument("--connect-timeout", type=float, default=5.0)
    parser.add_argument("--mode", choices=("preview", "virtual-camera", "both"), default="preview")
    parser.add_argument("--backend", default="unitycapture", help="pyvirtualcam backend (Windows default: unitycapture)")
    parser.add_argument("--device", default=None, help="Optional exact virtual-camera device name")
    parser.add_argument("--fps", type=float, default=None, help="Override virtual-camera output frame rate")
    parser.add_argument("--reconnect-delay", type=float, default=2.0,
                        help="Seconds to wait before reconnecting after USB/phone disconnect (default: 2)")
    parser.add_argument("--no-reconnect", action="store_true",
                        help="Exit instead of waiting for the phone to reconnect")
    args = parser.parse_args(argv)
    if args.reconnect_delay <= 0:
        parser.error("--reconnect-delay must be greater than zero")
    return args


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    while True:
        sock = None
        stream = None
        frames = None
        try:
            sock, stream, config = connect(args.host, args.port, args.connect_timeout)
            frames = iter_decoded_frames(stream, config)
            if args.mode == "preview":
                user_requested_stop = run_preview(frames, show_window=True)
            else:
                user_requested_stop = run_virtual_camera(
                    frames, args, config, show_window=(args.mode == "both")
                )
            if user_requested_stop:
                return 0
            if args.no_reconnect:
                print("Phone disconnected. Receiver stopped.")
                return 0
            print(f"Phone disconnected. Reconnecting in {args.reconnect_delay:g}s...")
        except KeyboardInterrupt:
            print("\\nStopped.")
            return 0
        except (OSError, EOFError, ProtocolError, ValueError, RuntimeError) as exc:
            print(f"Connection error: {exc}", file=sys.stderr)
            if args.no_reconnect:
                return 1
            print(f"Retrying in {args.reconnect_delay:g}s...")
        finally:
            if frames is not None and hasattr(frames, "close"):
                frames.close()
            if sock is not None:
                if stream is not None:
                    stream.close()
                sock.close()
        time.sleep(args.reconnect_delay)


if __name__ == "__main__":
    raise SystemExit(main())
