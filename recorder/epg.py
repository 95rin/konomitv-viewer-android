"""XMLTV worker and bearer-only handler for the winmax recorder."""
import gzip
import hashlib
import hmac
import http.client
import ipaddress
import io
import json
import os
import re
import socket
import tempfile
import threading
import time
import xml.etree.ElementTree as ET
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import urljoin, urlsplit

LIMIT = 64 * 1024 * 1024
BASE = Path(__file__).resolve().parent
CACHE = BASE / 'epg.snapshot'
slots = threading.BoundedSemaphore(4)


def public(address):
    ip = ipaddress.ip_address(address)
    ip = getattr(ip, 'ipv4_mapped', None) or ip
    return ip.is_global and not (ip.is_multicast or ip.is_reserved or getattr(ip, "is_site_local", False))


def bounded(source):
    output = io.BytesIO()
    while True:
        chunk = source.read(65536)
        if not chunk:
            return output.getvalue()
        if output.tell() + len(chunk) > LIMIT:
            raise ValueError()
        output.write(chunk)


def download(url):
    for _ in range(6):
        u = urlsplit(url)
        if u.scheme not in ('http', 'https') or not u.hostname or u.username is not None:
            raise ValueError()
        cls = http.client.HTTPSConnection if u.scheme == 'https' else http.client.HTTPConnection
        conn = cls(u.hostname, u.port, timeout=30)
        try:
            addresses = socket.getaddrinfo(u.hostname, conn.port, type=socket.SOCK_STREAM)
            if not addresses or not all(public(a[4][0]) for a in addresses):
                raise ValueError()
            # Pin the checked numeric address while preserving Host and TLS SNI.
            address = addresses[0][4]
            conn._create_connection = lambda *args, **kw: socket.create_connection(address[:2], 30)
            conn.request('GET', (u.path or '/') + ('?' + u.query if u.query else ''),
                         headers={'User-Agent': 'Mozilla/5.0', 'Accept-Encoding': 'identity'})
            with conn.getresponse() as response:
                if response.status in (301, 302, 303, 307, 308):
                    url = urljoin(url, response.headers['Location'])
                    continue
                if response.status != 200:
                    print('epg download status', response.status, flush=True)
                    raise ValueError()
                length = response.length
                if length and length > LIMIT:
                    raise ValueError()
                data = bounded(response)
                if length is not None and len(data) != length:
                    raise EOFError()
                if data.startswith(b'\x1f\x8b'):
                    with gzip.GzipFile(fileobj=io.BytesIO(data)) as stream:
                        data = bounded(stream)
                return url, data
        finally:
            conn.close()
    raise ValueError()


def validate(data):
    channels = programmes = 0
    future = False
    now = datetime.now(timezone.utc)
    if b'<!ENTITY' in data.replace(b'\0', b''):
        raise ValueError()
    events = ET.iterparse(io.BytesIO(data), events=('start', 'end'))
    _, root = next(events)
    if root.tag != 'tv':
        raise ValueError()
    depth = 1
    for event, node in events:
        if event == 'start':
            depth += 1
            continue
        depth -= 1
        if depth != 1:
            continue
        if node.tag == 'channel' and node.get('id'):
            channels += 1
        if node.tag == 'programme' and node.get('channel'):
            programmes += 1
            if not future:
                raw = node.get('start', '').replace(' ', '')
                try:
                    future = datetime.strptime(raw + ('+0000' if len(raw) == 14 else ''),
                                               '%Y%m%d%H%M%S%z') > now
                except ValueError:
                    pass
        root.clear()
    if not (channels and programmes and future):
        raise ValueError()
    return channels, programmes


def snapshot():
    with CACHE.open('rb') as stream:
        return json.loads(stream.readline(1024))


def refresh(previous, drops):
    stage = 'playlist'
    try:
        origin, playlist = download((BASE / 'playlist.url').read_text().strip())
        header = next(line for line in playlist.decode('utf-8-sig').splitlines()
                      if line.strip().startswith('#EXTM3U'))
        feed = re.search(r'\s(?:url-tvg|x-tvg-url)\s*=\s*"([^"]+)"', header, re.I)[1]
        stage = 'xmltv'
        _, data = download(urljoin(origin, feed))
        stage = 'validate'
        channels, count = validate(data)
        if count * 2 < previous and drops < 2:
            print('epg count', count, flush=True)
            return previous, drops + 1, False
        stage = 'publish'
        meta = dict(count=count, fetched=int(time.time()), tag='"' + hashlib.sha256(data).hexdigest() + '"')
        with tempfile.NamedTemporaryFile(dir=BASE, delete=False) as stream:
            path = Path(stream.name)
            try:
                stream.write(json.dumps(meta).encode() + b'\n')
                with gzip.GzipFile(fileobj=stream, mode='wb', compresslevel=6) as gz:
                    gz.write(data)
                size = stream.tell()
                stream.flush()
                os.fsync(stream.fileno())
                os.replace(path, CACHE)
            finally:
                path.unlink(missing_ok=True)
        print('epg published', len(data), size, channels, count, flush=True)
        return count, 0, True
    except Exception as exc:
        print('epg', stage, type(exc).__name__, flush=True)
        return previous, 0, False


def worker():
    try:
        previous = snapshot()['count']
    except Exception:
        previous = 0
    drops = failures = 0
    while True:
        previous, drops, ok = refresh(previous, drops)
        minutes = 180 if ok else (5, 15, 60)[min(failures, 2)]
        failures = 0 if ok else failures + 1
        time.sleep(minutes * 60)


def unavailable(handler):
    body = b'{"error":"epg_unavailable"}'
    handler.send_response(503)
    handler.send_header('Retry-After', '300')
    handler.send_header('Content-Type', 'application/json')
    handler.send_header('Content-Length', str(len(body)))
    handler.end_headers()
    handler.wfile.write(body)


def serve(handler, token):
    handler.connection.settimeout(15)
    try:
        if not hmac.compare_digest(handler.headers.get('Authorization', '').encode(),
                                   ('Bearer ' + token).encode()):
            return handler.send_json({'error': 'unauthorized'}, 401)
        if not slots.acquire(False):
            return unavailable(handler)
        try:
            try:
                stream = CACHE.open('rb')
            except OSError:
                return unavailable(handler)
            with stream:
                try:
                    meta = json.loads(stream.readline(1024))
                    size = os.fstat(stream.fileno()).st_size - stream.tell()
                    tag, fetched = meta['tag'], int(meta['fetched'])
                    if size <= 0:
                        raise ValueError()
                except (ValueError, KeyError, TypeError):
                    return unavailable(handler)
                match = handler.headers.get('If-None-Match') == tag
                handler.send_response(304 if match else 200)
                handler.send_header('Content-Type', 'application/gzip')
                handler.send_header('ETag', tag)
                handler.send_header('X-EPG-Fetched-At', datetime.fromtimestamp(fetched, timezone.utc).isoformat())
                handler.send_header('X-EPG-Stale', str(time.time() - fetched >= 21600).lower())
                handler.send_header('Content-Length', str(size))
                handler.end_headers()
                if not match:
                    while chunk := stream.read(65536):
                        handler.wfile.write(chunk)
        finally:
            slots.release()
    except OSError:
        pass
