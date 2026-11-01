#!/usr/bin/env python3
"""Loopback-only cache for Gradle when the host exposes Python network access."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit, unquote
import argparse
import threading
import urllib.error
import urllib.request

ORIGINS = {
    'google': 'https://dl.google.com/dl/android/maven2/',
    'central': 'https://repo.maven.apache.org/maven2/',
    'plugins': 'https://plugins.gradle.org/m2/',
}
CACHE = Path(__file__).resolve().parents[1] / '.android-dev/maven-cache'
locks = {}
locks_guard = threading.Lock()

class Handler(BaseHTTPRequestHandler):
    def do_HEAD(self):
        self.serve(False)

    def do_GET(self):
        self.serve(True)

    def serve(self, body):
        path = unquote(urlsplit(self.path).path).lstrip('/')
        parts = path.split('/', 1)
        if len(parts) != 2 or parts[0] not in ORIGINS:
            self.send_error(404)
            return
        destination = (CACHE / path).resolve()
        if not destination.is_relative_to(CACHE.resolve()):
            self.send_error(400)
            return
        with locks_guard:
            lock = locks.setdefault(path, threading.Lock())
        try:
            with lock:
                if not destination.exists():
                    destination.parent.mkdir(parents=True, exist_ok=True)
                    partial = destination.with_name(destination.name + '.partial')
                    print('Fetching ' + path, flush=True)
                    with urllib.request.urlopen(ORIGINS[parts[0]] + parts[1], timeout=45) as response, partial.open('wb') as output:
                        while chunk := response.read(1024 * 1024):
                            output.write(chunk)
                    partial.replace(destination)
                    print('Cached ' + path, flush=True)
            self.send_response(200)
            self.send_header('Content-Length', str(destination.stat().st_size))
            self.end_headers()
            if body:
                with destination.open('rb') as data:
                    while chunk := data.read(1024 * 1024):
                        self.wfile.write(chunk)
        except urllib.error.HTTPError as error:
            self.send_error(error.code)
        except (BrokenPipeError, ConnectionResetError):
            pass
        except Exception as error:
            print(type(error).__name__ + ' for ' + path, flush=True)
            self.send_error(502)

    def log_message(self, *_):
        pass

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--port', type=int, default=8767)
    args = parser.parse_args()
    print('Maven cache listening on loopback:' + str(args.port), flush=True)
    ThreadingHTTPServer(('127.0.0.1', args.port), Handler).serve_forever()
