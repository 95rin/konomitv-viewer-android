#!/usr/bin/env python3
"""IPTV live relay/transcoder for winmax WSL (v2, local-feed design).

The source CDN rejects ffmpeg's HTTP stack, so this service downloads
the HLS segments itself (same proven path as the recorder), re-serves
the raw TS to local ffmpeg processes over loopback HTTP, and publishes
their transcoded output as adaptive HLS (1080/720/480/360, H.264).
Sessions start on demand and stop after an idle timeout.
Auth mirrors the recorder: Bearer token (or ?token=).
"""
from collections import OrderedDict
import glob
import hashlib
import json
import os
import re
import secrets
import shutil
import subprocess
import threading
import time
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

BASE = Path(__file__).resolve().parent
TOKEN = (BASE / 'token').read_text().strip()
PORT = int(os.environ.get('IPTV_RELAY_PORT', '8932'))
HLS_ROOT = Path('/mnt/c/iptv-recorder/hls')
IDLE_TIMEOUT = 120
MAX_SESSIONS = 2
BUFFER_CAP = 24 * 1024 * 1024
UA = {'User-Agent': 'Mozilla/5.0'}

RENDITIONS = [
    ('1080', 1920, 1080, '2800k', '3200k', 3400000),
    ('720', 1280, 720, '1400k', '1600k', 1600000),
    ('480', 854, 480, '800k', '950k', 950000),
    ('360', 640, 360, '450k', '550k', 550000),
]


def find_ffmpeg():
    env = os.environ.get('IPTV_FFMPEG')
    if env:
        return env
    hits = sorted(glob.glob('/mnt/c/iptv-recorder/ffpkg/*/bin/ffmpeg.exe'))
    return hits[0] if hits else '/mnt/c/iptv-recorder/bin/ffmpeg.exe'


FFMPEG = find_ffmpeg()


def win_path(p: Path) -> str:
    s = str(p)
    for mnt, drv in (('/mnt/c/', 'C:\\'), ('/mnt/d/', 'D:\\')):
        if s.startswith(mnt):
            return drv + s[len(mnt):].replace('/', '\\')
    return s


def http_get(url, timeout=30):
    if urllib.parse.urlsplit(url).scheme not in ('http', 'https'):
        raise ValueError('unsupported url scheme')
    req = urllib.request.Request(url, headers=UA)
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read()


class Session:
    def __init__(self, key, stream):
        self.key = key
        self.stream = stream
        self.shash = hashlib.sha256(stream.encode()).hexdigest()
        self.dir = HLS_ROOT / key
        self.procs = []
        self.last_access = time.time()
        self.started_at = time.time()
        self.mode = None
        self.error = None
        self.ready = threading.Event()
        self.start_error = None
        self._stop = threading.Event()
        self._buf = bytearray()
        self._buf_base = 0  # absolute offset of _buf[0]
        self._cond = threading.Condition()

    # ---------- ingest ----------
    def _resolve_media(self, url):
        text = http_get(url).decode('utf-8', 'replace')
        if '#EXT-X-STREAM-INF' in text:
            for ln in text.splitlines():
                ln = ln.strip()
                if ln and not ln.startswith('#'):
                    return urllib.parse.urljoin(url, ln), \
                        http_get(urllib.parse.urljoin(url, ln)).decode('utf-8', 'replace')
        return url, text

    def _download_loop(self):
        try:
            media_url, text = self._resolve_media(self.stream)
            next_seq = None
            while not self._stop.is_set():
                seq0 = None
                segs = []
                for ln in text.splitlines():
                    ln = ln.strip()
                    m = re.match(r'#EXT-X-MEDIA-SEQUENCE:(\d+)', ln)
                    if m:
                        seq0 = int(m.group(1))
                    elif ln and not ln.startswith('#'):
                        segs.append(ln)
                if seq0 is None:
                    seq0 = 0
                if next_seq is None:
                    # Start near the live edge: keep only the last segment.
                    next_seq = seq0 + max(0, len(segs) - 1)
                for i, uri in enumerate(segs):
                    seq = seq0 + i
                    if seq < next_seq:
                        continue
                    data = http_get(urllib.parse.urljoin(media_url, uri),
                                    timeout=30)
                    with self._cond:
                        self._buf += data
                        excess = len(self._buf) - BUFFER_CAP
                        if excess > 0:
                            del self._buf[:excess]
                            self._buf_base += excess
                        self._cond.notify_all()
                    next_seq = seq + 1
                    if self._stop.is_set():
                        return
                time.sleep(3)
                text = http_get(media_url).decode('utf-8', 'replace')
        except Exception as e:  # ingest died; session will be reaped
            self.error = f'ingest: {type(e).__name__}'
            with self._cond:
                self._cond.notify_all()

    def read_from(self, offset):
        """Block until data beyond offset exists; return (chunk, new_offset)
        or (None, offset) when the session is stopping/dead."""
        with self._cond:
            while True:
                end = self._buf_base + len(self._buf)
                if offset < self._buf_base:
                    offset = self._buf_base
                if offset < end:
                    start = offset - self._buf_base
                    chunk = bytes(self._buf[start:start + 262144])
                    return chunk, offset + len(chunk)
                if self._stop.is_set() or self.error:
                    return None, offset
                self._cond.wait(timeout=10)

    def live_offset(self):
        with self._cond:
            return self._buf_base + len(self._buf)

    # ---------- transcode ----------
    def alive(self):
        return bool(self.procs) and all(p.poll() is None for p in self.procs)

    def start(self):
        if self.dir.exists():
            shutil.rmtree(self.dir, ignore_errors=True)
        self.dir.mkdir(parents=True, exist_ok=True)
        threading.Thread(target=self._download_loop, daemon=True).start()
        # Wait for the first bytes so ffmpeg opens a live stream.
        deadline = time.time() + 30
        while self.live_offset() == 0:
            if self.error or time.time() > deadline:
                raise RuntimeError(self.error or 'ingest timeout')
            time.sleep(0.3)
        feed = f'http://127.0.0.1:{PORT}/feed/{self.key}?token={TOKEN}'
        fc = ('[0:v]split=4[s0][s1][s2][s3];'
              '[s0]scale=1920:1080[v0];[s1]scale=1280:720[v1];'
              '[s2]scale=854:480[v2];[s3]scale=640:360[v3]')
        args = [FFMPEG, '-hide_banner', '-loglevel', 'warning',
                '-i', feed, '-filter_complex', fc]
        for i, (name, _w, _h, bv, mr, _bw) in enumerate(RENDITIONS):
            out = self.dir / f'{name}.m3u8'
            seg = self.dir / f'{name}_%05d.ts'
            args += ['-map', f'[v{i}]', '-map', '0:a:0',
                     '-c:v', 'libx264', '-preset', 'ultrafast',
                     '-b:v', bv, '-maxrate', mr, '-c:a', 'copy',
                     '-f', 'hls', '-hls_time', '4', '-hls_list_size', '6',
                     '-hls_flags', 'delete_segments',
                     '-hls_segment_filename', win_path(seg), win_path(out)]
        # ffmpeg diagnostics can include the authenticated feed address.
        p = subprocess.Popen(args, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        self.procs.append(p)
        deadline = time.time() + 40
        while time.time() < deadline:
            if p.poll() is not None:
                raise RuntimeError('ffmpeg exited during startup')
            if all((self.dir / f'{n}.m3u8').exists()
                   for n, *_ in RENDITIONS):
                self.mode = 'software'
                return
            time.sleep(0.3)
        raise RuntimeError('ffmpeg startup timeout')

    def stop(self):
        self._stop.set()
        with self._cond:
            self._cond.notify_all()
        for p in self.procs:
            if p.poll() is None:
                p.terminate()
        for p in self.procs:
            try:
                p.wait(timeout=5)
            except subprocess.TimeoutExpired:
                p.kill()
        if self.mode != 'original':
            shutil.rmtree(self.dir, ignore_errors=True)

    def master_playlist(self):
        lines = ['#EXTM3U', '#EXT-X-VERSION:3']
        for name, w, h, _bv, _mr, bw in RENDITIONS:
            lines.append(f'#EXT-X-STREAM-INF:BANDWIDTH={bw},RESOLUTION={w}x{h}')
            lines.append(f'{name}.m3u8')
        return '\n'.join(lines) + '\n'


class OriginalSession(Session):
    def __init__(self, key, stream):
        super().__init__(key, stream)
        self.mode = 'original'
        self.media_url = None
        self.bandwidth = 2500000
        self.resolution = None
        self.proxy = {}
        self.cache = OrderedDict()
        self.generation = 0
        self.last_seen = OrderedDict()
        self.proxy_lock = threading.Lock()

    def alive(self):
        return self.media_url is not None and not self.error and not self._stop.is_set()

    @staticmethod
    def _playlist(url):
        lines = http_get(url).decode('utf-8-sig').splitlines()
        if not lines or lines[0].strip() != '#EXTM3U':
            raise ValueError('invalid playlist')
        return lines

    def start(self):
        lines = self._playlist(self.stream)
        variants = []
        attrs = None
        for line in lines:
            line = line.strip()
            if line.startswith('#EXT-X-STREAM-INF:'):
                if attrs is not None:
                    raise ValueError('missing variant')
                attrs = line.split(':', 1)[1]
            elif attrs is not None and line and not line.startswith('#'):
                bw = re.search(r'(?:^|,)\s*BANDWIDTH=(\d+)(?:,|$)', attrs)
                size = re.search(r'(?:^|,)\s*RESOLUTION=(\d+x\d+)(?:,|$)', attrs)
                variants.append((int(bw[1]) if bw else 0, size[1] if size else None, line))
                attrs = None
        if attrs is not None:
            raise ValueError('missing variant')
        if variants:
            bw, self.resolution, uri = max(variants, key=lambda item: item[0])
            self.bandwidth = bw or self.bandwidth
            self.media_url = self._absolute(self.stream, uri)
        else:
            self._check_media(lines)
            self.media_url = self.stream

    @staticmethod
    def _absolute(base, uri):
        url = urllib.parse.urljoin(base, uri)
        parts = urllib.parse.urlsplit(url)
        if parts.scheme not in ('http', 'https') or not parts.hostname:
            raise ValueError('invalid media address')
        return url

    @staticmethod
    def _check_media(lines):
        if not any(line.startswith(('#EXTINF:', '#EXT-X-TARGETDURATION:')) for line in lines):
            raise ValueError('expected media playlist')

    def master_playlist(self):
        info = f'#EXT-X-STREAM-INF:BANDWIDTH={self.bandwidth}'
        if self.resolution:
            info += f',RESOLUTION={self.resolution}'
        return f'#EXTM3U\n#EXT-X-VERSION:3\n{info}\nmedia.m3u8\n'

    def media_playlist(self):
        lines = self._playlist(self.media_url)
        self._check_media(lines)
        current = {}

        def register(prefix, uri):
            url = self._absolute(self.media_url, uri)
            digest = hashlib.sha256(url.encode()).hexdigest()[:20]
            ext = Path(urllib.parse.urlsplit(url).path).suffix
            if not re.fullmatch(r'\.[a-zA-Z0-9]{1,8}', ext):
                ext = ''
            name = prefix + '_' + digest + ('.ts' if prefix == 'seg' else ext)
            current[name] = url
            return name

        for i, line in enumerate(lines):
            if line.startswith(('#EXT-X-MAP:', '#EXT-X-KEY:')):
                prefix = 'map' if line.startswith('#EXT-X-MAP:') else 'key'
                lines[i] = re.sub(r'([:,]\s*URI=")([^"]+)"',
                                  lambda m: m[1] + register(prefix, m[2]) + '"', line)
            elif line.strip() and not line.lstrip().startswith('#'):
                lines[i] = register('seg', line.strip())

        with self.proxy_lock:
            self.generation += 1
            self.proxy.update(current)
            for name in current:
                self.last_seen[name] = self.generation
                self.last_seen.move_to_end(name)
            while self.last_seen:
                oldest = next(iter(self.last_seen.values()))
                if len(self.proxy) <= 128 and self.generation - oldest < 4:
                    break
                name, _ = self.last_seen.popitem(last=False)
                del self.proxy[name]
                self.cache.pop(name, None)
        return '\n'.join(lines) + '\n'

    def item(self, name):
        with self.proxy_lock:
            url = self.proxy.get(name)
            if url is None:
                return None
            if name in self.cache:
                self.cache.move_to_end(name)
                return self.cache[name]
        data = http_get(url)
        with self.proxy_lock:
            if name in self.proxy:
                self.cache[name] = data
                if len(self.cache) > 16:
                    self.cache.popitem(last=False)
        return data


sessions = {}
by_stream = {}
lock = threading.Lock()


def drop_session(key):
    s = sessions.pop(key, None)
    if s is not None:
        by_stream.pop((s.shash, s.mode == 'original'), None)


def get_session(stream, mode=None):
    if urllib.parse.urlsplit(stream).scheme not in ('http', 'https'):
        raise ValueError('unsupported stream scheme')
    shash = hashlib.sha256(stream.encode()).hexdigest()
    original = mode == 'original'
    identity = (shash, original)
    with lock:
        key = by_stream.get(identity)
        s = sessions.get(key) if key else None
        if s is not None and s.ready.is_set() and (not s.alive() or s.error):
            s.stop()
            drop_session(key)
            s = None
        if s is None:
            if len(sessions) >= MAX_SESSIONS:
                oldest = min(sessions.values(), key=lambda x: x.last_access)
                oldest.stop()
                drop_session(oldest.key)
            session_type = OriginalSession if original else Session
            s = session_type(secrets.token_hex(8), stream)
            sessions[s.key] = s
            by_stream[identity] = s.key
            creator = True
        else:
            creator = False
    if creator:
        try:
            s.start()
        except Exception as e:
            s.start_error = e
            s.stop()
            with lock:
                drop_session(s.key)
        finally:
            s.ready.set()
        if s.start_error is not None:
            raise s.start_error
    else:
        s.ready.wait(timeout=70)
        if s.start_error is not None:
            raise s.start_error
    s.last_access = time.time()
    return s


def janitor():
    while True:
        time.sleep(15)
        now = time.time()
        with lock:
            for key in list(sessions):
                s = sessions[key]
                if not s.ready.is_set():
                    continue
                if now - s.last_access > IDLE_TIMEOUT or not s.alive():
                    s.stop()
                    drop_session(key)


class Handler(BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'

    def log_message(self, fmt, *args):
        pass

    def _auth_ok(self, qs):
        if self.headers.get('Authorization') == 'Bearer ' + TOKEN:
            return True
        return qs.get('token', [''])[0] == TOKEN

    def _send(self, code, body, ctype='application/json'):
        if isinstance(body, str):
            body = body.encode()
        self.send_response(code)
        self.send_header('Content-Type', ctype)
        self.send_header('Content-Length', str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        u = urllib.parse.urlsplit(self.path)
        qs = urllib.parse.parse_qs(u.query)
        parts = [p for p in u.path.split('/') if p]
        if parts[:1] == ['feed'] and len(parts) == 2:
            if not self._auth_ok(qs):
                return self._send(401, '{"error":"unauthorized"}')
            with lock:
                s = sessions.get(parts[1])
            if s is None or s.mode == 'original':
                return self._send(404, '{"error":"no session"}')
            return self._feed(s)
        if parts[:1] == ['api'] and parts[1:2] == ['live']:
            if not self._auth_ok(qs):
                return self._send(401, '{"error":"unauthorized"}')
            if len(parts) == 2:
                with lock:
                    data = [{'key': s.key, 'mode': s.mode,
                             'age_s': int(time.time() - s.started_at),
                             'idle_s': int(time.time() - s.last_access)}
                            for s in sessions.values()]
                return self._send(200, json.dumps(data))
            if parts[2:3] == ['master']:
                stream = qs.get('stream', [''])[0]
                if not stream:
                    return self._send(400, '{"error":"stream required"}')
                try:
                    s = get_session(stream, qs.get('mode', [''])[0])
                except Exception:
                    return self._send(502, json.dumps({'error': 'startup failed'}))
                return self._send(200, json.dumps(
                    {'key': s.key, 'master': f'/hls/{s.key}/master.m3u8'}))
        if parts[:1] == ['hls'] and len(parts) == 3:
            key, fname = parts[1], parts[2]
            with lock:
                s = sessions.get(key)
            if s is None:
                return self._send(404, '{"error":"no session"}')
            s.last_access = time.time()
            if fname == 'master.m3u8':
                if not self._auth_ok(qs):
                    return self._send(401, '{"error":"unauthorized"}')
                return self._send(200, s.master_playlist(),
                                  'application/vnd.apple.mpegurl')
            if s.mode == 'original':
                try:
                    if fname == 'media.m3u8':
                        data = s.media_playlist()
                        ctype = 'application/vnd.apple.mpegurl'
                    else:
                        data = s.item(fname)
                        ctype = 'video/mp2t' if fname.startswith('seg_') else 'application/octet-stream'
                except Exception:
                    return self._send(502, '{"error":"upstream failed"}')
                if data is None:
                    return self._send(404, '{"error":"not found"}')
                return self._send(200, data, ctype)
            if fname.endswith('.m3u8'):
                # Variant playlists are capability URLs like the segments:
                # the session key is issued only via the authenticated API
                # and players do not propagate ?token= from the master.
                f = s.dir / fname
                if not f.exists():
                    return self._send(404, '{"error":"not ready"}')
                return self._send(200, f.read_bytes(),
                                  'application/vnd.apple.mpegurl')
            if fname.endswith('.ts'):
                f = s.dir / fname
                if not f.exists():
                    return self._send(404, '{"error":"not found"}')
                return self._send(200, f.read_bytes(), 'video/mp2t')
        return self._send(404, '{"error":"not found"}')

    def _feed(self, s):
        self.send_response(200)
        self.send_header('Content-Type', 'video/mp2t')
        self.send_header('Connection', 'close')
        self.end_headers()
        self.close_connection = True
        offset = s.live_offset()
        try:
            while True:
                chunk, offset = s.read_from(offset)
                if chunk is None:
                    break
                self.wfile.write(chunk)
                self.wfile.flush()
        except (BrokenPipeError, ConnectionResetError):
            pass

    def do_POST(self):
        u = urllib.parse.urlsplit(self.path)
        qs = urllib.parse.parse_qs(u.query)
        parts = [p for p in u.path.split('/') if p]
        if parts == ['api', 'live', 'stop'] and self._auth_ok(qs):
            n = int(self.headers.get('Content-Length') or 0)
            body = json.loads(self.rfile.read(n) or b'{}')
            with lock:
                s = sessions.get(body.get('key', ''))
                if s is not None:
                    drop_session(s.key)
            if s:
                s.stop()
            return self._send(200, '{"stopped":true}')
        return self._send(404, '{"error":"not found"}')


if __name__ == '__main__':
    HLS_ROOT.mkdir(parents=True, exist_ok=True)
    threading.Thread(target=janitor, daemon=True).start()
    print(f'relay v2 on :{PORT} ffmpeg={FFMPEG}', flush=True)
    ThreadingHTTPServer(('0.0.0.0', PORT), Handler).serve_forever()
