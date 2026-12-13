"""Real OS byte transport fixture for SDK desktop tests (not a Docker emulator)."""
import ctypes
from ctypes import wintypes
import json
import pathlib
import sys


def windows_transport(name):
    api = ctypes.WinDLL("kernel32", use_last_error=True)
    api.CreateNamedPipeW.argtypes = [wintypes.LPCWSTR] + [wintypes.DWORD] * 6 + [wintypes.LPVOID]
    api.CreateNamedPipeW.restype = wintypes.HANDLE
    api.ConnectNamedPipe.argtypes = [wintypes.HANDLE, wintypes.LPVOID]
    api.ConnectNamedPipe.restype = wintypes.BOOL
    for method in [api.ReadFile, api.WriteFile]:
        method.argtypes = [wintypes.HANDLE, wintypes.LPVOID, wintypes.DWORD,
                           ctypes.POINTER(wintypes.DWORD), wintypes.LPVOID]
        method.restype = wintypes.BOOL
    api.CloseHandle.argtypes = [wintypes.HANDLE]
    api.CloseHandle.restype = wintypes.BOOL
    api.FlushFileBuffers.argtypes = [wintypes.HANDLE]
    api.FlushFileBuffers.restype = wintypes.BOOL
    api.DisconnectNamedPipe.argtypes = [wintypes.HANDLE]
    api.DisconnectNamedPipe.restype = wintypes.BOOL

    handle = api.CreateNamedPipeW("\\\\.\\pipe\\" + name, 3, 8, 1, 8192, 8192, 0, None)
    if handle == ctypes.c_void_p(-1).value:
        raise ctypes.WinError(ctypes.get_last_error())

    def read(size=8192):
        buffer = ctypes.create_string_buffer(size)
        count = wintypes.DWORD()
        if not api.ReadFile(handle, buffer, size, ctypes.byref(count), None):
            error = ctypes.get_last_error()
            if error in (109, 232, 233):
                return b""
            raise ctypes.WinError(error)
        return buffer.raw[:count.value]

    def write(data):
        # Small writes deliberately fragment headers and UTF-8 sequences.
        for offset in range(0, len(data), 3):
            part = data[offset:offset + 3]
            buffer = ctypes.create_string_buffer(part)
            count = wintypes.DWORD()
            if not api.WriteFile(handle, buffer, len(part), ctypes.byref(count), None):
                raise ctypes.WinError(ctypes.get_last_error())
            assert count.value == len(part)

    def accept():
        if not api.ConnectNamedPipe(handle, None) and ctypes.get_last_error() != 535:
            raise ctypes.WinError(ctypes.get_last_error())
    def flush():
        if not api.FlushFileBuffers(handle):
            error = ctypes.get_last_error()
            # The SDK may close immediately after consuming the fixed-length body.
            if error not in (109, 232, 233):
                raise ctypes.WinError(error)
    return accept, read, write, flush, lambda: api.DisconnectNamedPipe(handle), lambda: api.CloseHandle(handle)


def unix_transport(path):
    import socket
    listener = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    listener.bind(path)
    listener.listen(5)
    peer = None
    def accept():
        nonlocal peer
        peer, _ = listener.accept()
    def read(size=8192):
        return peer.recv(size)
    def write(data):
        for offset in range(0, len(data), 3):
            peer.sendall(data[offset:offset + 3])
    def disconnect():
        peer.close()
    return accept, read, write, lambda: None, disconnect, listener.close

def serve(endpoint, ready_file):
    if endpoint.startswith("npipe:////./pipe/"):
        transport = windows_transport(endpoint.removeprefix("npipe:////./pipe/"))
    else:
        assert endpoint.startswith("unix://")
        transport = unix_transport(endpoint.removeprefix("unix://"))
    accept, read, write, flush, disconnect, close = transport
    def fixed(status, body):
        write(f"HTTP/1.1 {status}\r\nContent-Length: {len(body)}\r\n\r\n".encode() + body)
        flush()

    pathlib.Path(ready_file).write_text("ready", encoding="utf-8")
    completed = 0
    try:
        while True:
            accept()
            try:
                data = b""
                while b"\r\n\r\n" not in data:
                    part = read()
                    assert part, "Client disconnected before request"
                    data += part
                    assert len(data) <= 32768
                head, body = data.split(b"\r\n\r\n", 1)
                lines = head.decode("ascii").split("\r\n")
                method, path, _ = lines[0].split(" ")
                headers = dict(line.lower().split(": ", 1) for line in lines[1:])
                length = int(headers.get("content-length", "0"))
                assert length <= 65536
                while len(body) < length:
                    part = read(length - len(body))
                    assert part
                    body += part
                if path == "/v1.51/_ping":
                    assert method == "GET"
                    fixed("200 OK", b"OK")
                elif path.endswith("/json"):
                    fixed("200 OK", json.dumps({"Id": path.split("/")[-2], "Config": {"Tty": True}}).encode())
                elif "/logs?" in path:
                    assert method == "GET"
                    marker = b"spike-ready\n"
                    write(b"HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n" +
                          f"{len(marker):x}\r\n".encode() + marker + b"\r\n")
                    assert read() == b"", "Expected cancellation of idle logs"
                elif path.endswith("/exec"):
                    assert method == "POST" and json.loads(body)["AttachStdin"]
                    fixed("201 Created", json.dumps({"Id": "b" * 64}).encode())
                elif path.endswith("/start"):
                    assert method == "POST" and json.loads(body)["Tty"]
                    write(b"HTTP/1.1 101 UPGRADED\r\nConnection: Upgrade\r\nUpgrade: tcp\r\n\r\nspike-exec-ready\n")
                    line = b""
                    while not line.endswith(b"\n"):
                        part = read()
                        assert part
                        line += part
                    assert line == "UTF8-привет\n".encode()
                    write(b"spike-reply:" + line)
                    assert read() == b"", "Expected cancellation of idle terminal"
                else:
                    raise AssertionError(f"Unexpected request: {method} {path}")
                print("PASS", method, path.split("?")[0], flush=True)
                completed += 1
                pathlib.Path(ready_file).write_text(str(completed), encoding="utf-8")
            finally:
                disconnect()
    finally:
        close()


if __name__ == "__main__":
    serve(sys.argv[1], sys.argv[2])
