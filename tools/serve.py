"""Shows TV OS to the TVs in your home: any TV with a web browser can open it. Python 3, nothing else needed.

    python serve.py            then type the address it prints into the TV's browser
    python serve.py 9000       on another port
    python serve.py 9000 127.0.0.1       for this computer only

Only the files in the "web" folder are given out, read only, and only while this window is open.
"""
import http.server, os, re, socket, sys

WEB = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "web"))
PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 8090
ONLY = sys.argv[2] if len(sys.argv) > 2 else ""


class Handler(http.server.SimpleHTTPRequestHandler):
    extensions_map = {**http.server.SimpleHTTPRequestHandler.extensions_map, ".js": "text/javascript", ".mp4": "video/mp4", ".wav": "audio/wav", ".woff": "font/woff"}

    def __init__(self, *a, **k):
        super().__init__(*a, directory=WEB, **k)

    def list_directory(self, path):
        self.send_error(404)

    def do_GET(self):
        """Films are asked for in pieces: without that they play once and stop."""
        m = re.match(r"bytes=(\d+)-(\d*)$", self.headers.get("Range", ""))
        path = self.translate_path(self.path)
        if not m or not os.path.isfile(path):
            return super().do_GET()
        size = os.path.getsize(path)
        a, b = int(m[1]), min(int(m[2]) if m[2] else size - 1, size - 1)
        if a > b:
            self.send_error(416)
            return
        self.send_response(206)
        self.send_header("Content-Type", self.guess_type(path))
        self.send_header("Content-Range", "bytes %d-%d/%d" % (a, b, size))
        self.send_header("Content-Length", str(b - a + 1))
        self.end_headers()
        with open(path, "rb") as f:
            f.seek(a)
            try:
                self.wfile.write(f.read(b - a + 1))
            except OSError:
                pass

    def end_headers(self):
        self.send_header("Accept-Ranges", "bytes")
        super().end_headers()

    def log_message(self, *a):
        pass


def here():
    """This computer's address in your home."""
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("192.0.2.1", 9))  # (nothing is sent: this only asks which way out it would take)
        return s.getsockname()[0]
    except OSError:
        return "127.0.0.1"
    finally:
        s.close()


if __name__ == "__main__":
    print("\n  TV OS is being shown to your home.\n\n  On the TV: open its web browser and go to\n\n      http://%s:%d\n\n  Leave this window open. Ctrl+C ends it.\n" % (ONLY or here(), PORT))
    try:
        http.server.ThreadingHTTPServer((ONLY, PORT), Handler).serve_forever()
    except KeyboardInterrupt:
        pass
