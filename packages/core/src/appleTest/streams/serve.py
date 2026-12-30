"""Serves the HLS segments beside this file as a film, an open window and a stream that ends.

Usage: python3 serve.py [port]
"""

import http.server
import pathlib
import sys
import threading
import time

HERE = pathlib.Path(__file__).resolve().parent
OPEN_SEGMENTS = 6
END_AFTER_SECONDS = 15
RESTART_AFTER_SECONDS = 30
SEGMENT_SECONDS = 2
asked_at = {}
requests = {}
request_received = threading.Condition()


def cut(age, ended):
    lines = (HERE / "vod.m3u8").read_text().splitlines()
    names = [line for line in lines if line.endswith(".ts")]
    first = int(age // SEGMENT_SECONDS)
    body = []
    for index in range(first, first + OPEN_SEGMENTS):
        if index and index % len(names) == 0:
            body.append("#EXT-X-DISCONTINUITY")
        body += [f"#EXTINF:{SEGMENT_SECONDS:.6f},", names[index % len(names)]]
    head = [
        "#EXTM3U",
        "#EXT-X-VERSION:3",
        f"#EXT-X-TARGETDURATION:{SEGMENT_SECONDS}",
        f"#EXT-X-MEDIA-SEQUENCE:{first}",
        f"#EXT-X-DISCONTINUITY-SEQUENCE:{max(first - 1, 0) // len(names)}",
    ]
    end = ["#EXT-X-ENDLIST"] if ended else []
    return "\n".join(head + body + end) + "\n"


class Handler(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, directory=str(HERE), **kwargs)

    def do_HEAD(self):
        if self.path.partition("?")[0] == "/silent.mp4":
            return self.do_GET()
        return super().do_HEAD()

    def do_GET(self):
        path, _, token = self.path.partition("?")
        name = path.lstrip("/")
        if name == "count":
            with request_received:
                request_received.wait_for(lambda: token in requests, timeout=3)
                count = requests.pop(token, 0)
            return self.answer(str(count).encode(), "text/plain")
        if name in ("silent.mp4", "empty.m3u8"):
            with request_received:
                requests[token] = requests.get(token, 0) + 1
                request_received.notify_all()
            if name == "silent.mp4":
                return self.wait_for_disconnect()
            return self.answer(
                cut(0, True).split("#EXTINF:")[0].encode() + b"#EXT-X-ENDLIST\n"
            )
        if name == "missing.m3u8":
            return self.answer(cut(0, True).replace("seg2.ts", "absent.ts").encode())
        if name not in ("open.m3u8", "ending.m3u8"):
            return super().do_GET()
        # A quiet playlist starts over, so each test meets a fresh stream.
        now = time.monotonic()
        asked, last = asked_at.get(self.path, (now, now))
        if now - last > RESTART_AFTER_SECONDS:
            asked = now
        asked_at[self.path] = (asked, now)
        age = now - asked
        ended = name == "ending.m3u8" and age > END_AFTER_SECONDS
        body = cut(
            min(age, END_AFTER_SECONDS) if name == "ending.m3u8" else age, ended
        ).encode()
        self.answer(body)

    def wait_for_disconnect(self):
        self.connection.settimeout(RESTART_AFTER_SECONDS)
        self.close_connection = True
        try:
            self.connection.recv(1)
        except TimeoutError:
            return

    def answer(self, body, content_type="application/vnd.apple.mpegurl"):
        self.send_response(200)
        self.send_header("Content-Type", content_type)
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


port = int(sys.argv[1]) if len(sys.argv) > 1 else 8787
http.server.ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()
