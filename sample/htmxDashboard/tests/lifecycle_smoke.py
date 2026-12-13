"""Run the Linux dashboard against a disposable Unix socket. No Docker daemon needed."""
from http.client import HTTPConnection
from http.server import BaseHTTPRequestHandler
import json
from pathlib import Path
import socket
from socketserver import UnixStreamServer
import subprocess
import tempfile
import threading
import time
from urllib.parse import parse_qs, urlencode, urlsplit

BINARY = Path(__file__).resolve().parents[1] / "build/bin/linuxX64/debugExecutable/htmxDashboard.kexe"
LABEL = "dev.limebeck.dashboard."


class DockerStub(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def dispatch(self):
        fixture = self.server
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        url = urlsplit(self.path)
        path = url.path.removeprefix("/v1.51/containers/")
        fixture.requests.append((self.command, path))
        status, result = 204, None
        if path in ("old/json", "candidate/json"):
            name = path.split("/")[0]
            labels = {LABEL + "managed": "true"}
            if name == "candidate":
                labels.update({LABEL + "previous": "old", LABEL + "previous-running": str(fixture.was_running).lower()})
            running = fixture.running[name]
            status, result = 200, {
                "Id": name, "Config": {"Labels": labels},
                "State": {"Running": running, "Status": "running" if running else "exited"},
            }
        elif path == "candidate/stop":
            if not fixture.running["candidate"]:
                status = 304
            fixture.running["candidate"] = False
        elif path == "old/start":
            if fixture.fail_start:
                status, result = 500, {"message": "cannot start"}
            elif fixture.running["old"]:
                status = 304
            else:
                fixture.running["old"] = not fixture.exit_immediately
        elif path == "candidate" and self.command == "DELETE":
            fixture.removal = parse_qs(url.query)
        elif path == "create":
            fixture.bindings = json.loads(body)["HostConfig"]["PortBindings"]
            status, result = 201, {"Id": "new", "Warnings": []}
        elif path != "new/start":
            status, result = 404, {"message": "unexpected request"}
        data = json.dumps(result).encode() if result else b""
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    do_GET = do_POST = do_DELETE = dispatch


def exercise(fixture, port):
    def submit(path, **fields):
        fixture.requests = []
        fixture.removal = None
        conn = HTTPConnection("127.0.0.1", port, timeout=10)
        try:
            conn.request("POST", "/containers/" + path, urlencode(fields),
                         {"Content-Type": "application/x-www-form-urlencoded", "HX-Request": "true"})
            response = conn.getresponse()
            return response.status, response.getheader("HX-Redirect"), response.read()
        finally:
            conn.close()

    fixture.fail_start = fixture.exit_immediately = False
    for previous, original, candidate in [(True, False, False), (True, True, True), (False, False, True)]:
        fixture.was_running = previous
        fixture.running = {"old": original, "candidate": candidate}
        result = submit("candidate/rollback")
        assert result[:2] == (200, "/containers/old"), (result, fixture.requests)
        assert fixture.requests == [
            ("GET", "candidate/json"), ("GET", "old/json"), ("POST", "candidate/stop"),
            *([("POST", "old/start")] if previous else []),
            ("GET", "old/json"), ("DELETE", "candidate"),
        ], fixture.requests
        assert fixture.removal["v"] == ["false"]

    fixture.was_running = True
    fixture.running = {"old": False, "candidate": True}
    for fixture.fail_start, fixture.exit_immediately in [(True, False), (False, True)]:
        status, _, body = submit("candidate/rollback")
        assert status == 422 and b"retry rollback" in body, (status, body)
        assert fixture.removal is None
    fixture.exit_immediately = False
    assert submit("candidate/rollback")[:2] == (200, "/containers/old")
    assert fixture.removal["v"] == ["false"]

    ports = "\n".join(["127.0.0.1:8100:80/tcp", "127.0.0.1:8200:80/tcp", "127.0.0.1:0:80/udp"])
    result = submit("create", image="alpine", ports=ports)
    assert result[:2] == (200, "/containers/new"), result
    assert [p["HostPort"] for p in fixture.bindings["80/tcp"]] == ["8100", "8200"]
    assert [p["HostPort"] for p in fixture.bindings["80/udp"]] == ["0"]
    print("Rollback, recovery after failure and repeated port bindings passed")


def main():
    with tempfile.TemporaryDirectory(dir="/tmp") as directory:
        endpoint = directory + "/mock.sock"
        with UnixStreamServer(endpoint, DockerStub) as fixture, socket.socket() as probe:
            probe.bind(("127.0.0.1", 0))
            port = probe.getsockname()[1]
            probe.close()
            threading.Thread(target=fixture.serve_forever, daemon=True).start()
            process = subprocess.Popen([BINARY, "unix://" + endpoint, str(port)], stdout=subprocess.DEVNULL)
            try:
                for _ in range(200):
                    assert process.poll() is None, "dashboard exited early"
                    try:
                        socket.create_connection(("127.0.0.1", port), timeout=1).close()
                        break
                    except OSError:
                        time.sleep(0.05)
                exercise(fixture, port)
            finally:
                process.terminate()
                process.wait(timeout=5)
                fixture.shutdown()


if __name__ == "__main__":
    main()
