import gzip
import hashlib
import http.client
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from unittest.mock import patch

import epg

XML = b'<tv><channel id="a"/><programme channel="a" start="20990101120000 +0900" stop="20990101130000 +0900"><title>A</title></programme></tv>'


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        epg.serve(self, 'test')

    def log_message(self, *args):
        pass

    def send_json(self, obj, status):
        self.send_error(status)


class TestRelay(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        base = Path(tmp.name)
        (base / 'playlist.url').write_text('test')
        patches = patch.multiple(epg, BASE=base, CACHE=base / 'snapshot')
        patches.start()
        self.addCleanup(patches.stop)

    def refresh(self, count=0, drops=0, data=XML):
        with patch.object(epg, 'download', side_effect=[
                ('playlist', b'#EXTM3U url-tvg="guide"'), ('guide', data)]):
            return epg.refresh(count, drops)

    def test_counts(self):
        self.assertTrue(self.refresh()[2])
        old = epg.CACHE.read_bytes()
        for data in (XML[:-5], XML.replace(b'2099', b'2000'), b'<tv/>'):
            self.assertEqual((5, 0, False), self.refresh(5, 1, data))
        for i in range(2):
            self.assertEqual((5, i + 1, False), self.refresh(5, i))
        self.assertEqual(old, epg.CACHE.read_bytes())
        self.assertEqual((1, 0, True), self.refresh(5, 2))
        self.assertTrue(self.refresh(2)[2])

    def test_addresses(self):
        for ip in ['127.0.0.1', '10.1.2.3', '169.254.1.2', '100.100.1.1', '::1',
                   'fe80::1', '::ffff:192.168.1.1', 'fd00::1', '224.0.0.1']:
            self.assertFalse(epg.public(ip))
        with self.assertRaises(ValueError):
            epg.download('file:///tmp/foo')
        with patch.object(epg, 'LIMIT', 10), self.assertRaises(ValueError):
            epg.bounded(epg.io.BytesIO(XML))

    def test_redirect_rechecks_destination(self):
        with patch.object(epg.http.client, 'HTTPConnection') as client:
            connection = client.return_value
            connection.port = 80
            response = connection.getresponse.return_value.__enter__.return_value
            response.status = 302
            response.headers = {'Location': 'http://127.0.0.1/private'}
            with self.assertRaises(ValueError):
                epg.download('http://8.8.8.8/guide')
            connection.request.assert_called_once()

    def test_http(self):
        with ThreadingHTTPServer(('127.0.0.1', 0), Handler) as server:
            threading.Thread(target=server.serve_forever, daemon=True).start()
            def get(auth='Bearer test', tag=''):
                conn = http.client.HTTPConnection(*server.server_address)
                conn.request('GET', '/epg/xmltv?token=test', headers={
                    'Authorization': auth, 'If-None-Match': tag})
                r = conn.getresponse()
                return r.status, r.headers, r.read()
            try:
                self.assertEqual(get('')[0], 401)
                code, headers, body = get()
                self.assertEqual((code, headers['Retry-After'], body),
                                 (503, '300', b'{"error":"epg_unavailable"}'))
                self.refresh()
                code, headers, body = get()
                self.assertEqual((code, gzip.decompress(body)), (200, XML))
                self.assertEqual(headers['Content-Type'], 'application/gzip')
                self.assertNotIn('Content-Encoding', headers)
                tag = '"' + hashlib.sha256(XML).hexdigest() + '"'
                self.assertEqual(headers['ETag'], tag)
                self.assertEqual(headers['X-EPG-Stale'], 'false')
                with patch.object(epg.time, 'time', return_value=epg.datetime.fromisoformat(headers['X-EPG-Fetched-At']).timestamp() + 21601):
                    code, headers, body = get(tag=tag)
                    self.assertEqual((code, headers['X-EPG-Stale'], body), (304, 'true', b''))
            finally:
                server.shutdown()
