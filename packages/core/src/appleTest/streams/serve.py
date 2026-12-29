"""Serves the HLS segments beside this file as a film, an open window and a stream that ends.

Usage: python3 serve.py [port]
"""

import http.server
import pathlib
import sys
import time

HERE = pathlib.Path(__file__).resolve().parent
OPEN_SEGMENTS = 6
END_AFTER_SECONDS = 15
RESTART_AFTER_SECONDS = 30
SEGMENT_SECONDS = 2
asked_at = {}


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

    def do_GET(self):
        name = self.path.split("?")[0].lstrip("/")
        if name not in ("open.m3u8", "ending.m3u8"):
            return super().do_GET()
        # A quiet playlist starts over, so each test meets a fresh stream.
        now = time.monotonic()
        asked, last = asked_at.get(name, (now, now))
        if now - last > RESTART_AFTER_SECONDS:
            asked = now
        asked_at[name] = (asked, now)
        age = now - asked
        ended = name == "ending.m3u8" and age > END_AFTER_SECONDS
        body = cut(min(age, END_AFTER_SECONDS) if name == "ending.m3u8" else age, ended).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/vnd.apple.mpegurl")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


port = int(sys.argv[1]) if len(sys.argv) > 1 else 8787
http.server.ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()
