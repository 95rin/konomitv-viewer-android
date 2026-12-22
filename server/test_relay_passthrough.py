import json
import urllib.parse
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

with patch.object(Path, 'read_text', return_value='fixture'):
    if __package__:
        from . import iptv_relay as relay
    else:
        import iptv_relay as relay


SOURCE = 'https://example.invalid/live/index.m3u8'
MEDIA = b'#EXTM3U\n#EXT-X-TARGETDURATION:5\n#EXTINF:4,\nchunk.ts\n'


class PassthroughTest(unittest.TestCase):
    def setUp(self):
        root = tempfile.TemporaryDirectory()
        self.addCleanup(root.cleanup)
        for name, value in [('HLS_ROOT', Path(root.name)), ('sessions', {}), ('by_stream', {})]:
            replacement = patch.object(relay, name, value)
            replacement.start()
            self.addCleanup(replacement.stop)
        getter = patch.object(relay, 'http_get', return_value=MEDIA)
        self.fetch = getter.start()
        self.addCleanup(getter.stop)

    def original(self):
        return relay.get_session(SOURCE, 'original')

    def test_highest_bandwidth(self):
        self.fetch.return_value = (
            b'#EXTM3U\n#EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=9999999,BANDWIDTH=900000\nlo\n'
            b'#EXT-X-STREAM-INF:RESOLUTION=1920x1080,BANDWIDTH=4800000\nhi/live\n'
            b'#EXT-X-STREAM-INF:BANDWIDTH=1100000\nmid\n')
        s = self.original()
        self.assertEqual(self.fetch.call_count, 1)
        self.assertTrue(s.media_url.endswith('/live/hi/live'))
        self.assertEqual(s.master_playlist().splitlines(), [
            '#EXTM3U', '#EXT-X-VERSION:3',
            '#EXT-X-STREAM-INF:BANDWIDTH=4800000,RESOLUTION=1920x1080', 'media.m3u8'])
        self.assertTrue(s.alive())
        self.assertFalse(s.procs)
        s.stop()
        self.assertFalse(s.alive())

    def test_first_variant_and_default_metadata(self):
        self.fetch.return_value = b'#EXTM3U\n#EXT-X-STREAM-INF:CODECS="abc"\na\n#EXT-X-STREAM-INF:X=1\nb\n'
        s = self.original()
        self.assertTrue(s.media_url.endswith('/a'))
        self.assertIn('BANDWIDTH=2500000\nmedia.m3u8', s.master_playlist())

    def test_rewrite_and_cache(self):
        s = self.original()
        self.assertTrue(s.media_url == SOURCE)
        self.fetch.return_value = (
            b'#EXTM3U\n#EXT-X-MAP:URI="../init.mp4?v=1",BYTERANGE="32@0"\n'
            b'#EXT-X-KEY:METHOD=AES-128,URI="/k.bin",IV=0x01\n#EXTINF:4,\nchunk.ts?q=2\n')
        lines = s.media_playlist().splitlines()
        self.assertEqual(lines, s.media_playlist().splitlines())
        self.assertEqual(lines[3], '#EXTINF:4,')
        self.assertRegex(lines[1], r'^#EXT-X-MAP:URI="map_\w+\.mp4",BYTERANGE="32@0"$')
        self.assertRegex(lines[2], r'^#EXT-X-KEY:METHOD=AES-128,URI="key_\w+\.bin",IV=0x01$')
        self.assertRegex(lines[4], r'^seg_\w+\.ts$')
        for name, suffix in [(lines[1].split('"')[1], '/init.mp4?v=1'),
                             (lines[2].split('"')[1], '/k.bin'), (lines[4], '/live/chunk.ts?q=2')]:
            self.assertTrue(s.proxy[name].endswith(suffix))
            self.fetch.return_value = b'bytes'
            before = self.fetch.call_count
            self.assertEqual(s.item(name), b'bytes')
            self.assertEqual(s.item(name), b'bytes')
            self.assertEqual(self.fetch.call_count, before + 1)
            self.assertTrue(self.fetch.call_args.args[0] == s.proxy[name])

    def test_bounds_and_expiry(self):
        s = self.original()
        for i in range(5):
            self.fetch.return_value = MEDIA + ''.join(f'{i}-{j}.ts\n' for j in range(40)).encode()
            names = s.media_playlist().splitlines()[-40:]
            if not i:
                old = names[0]
            for name in names:
                s.item(name)
            self.assertLessEqual(len(s.proxy), 128)
            self.assertLessEqual(len(s.cache), 16)
        self.assertIsNone(s.item(old))

    def test_modes_and_eviction(self):
        with patch.object(relay.Session, 'start'), patch.object(relay.Session, 'alive', return_value=True):
            ladder = relay.get_session(SOURCE)
            original = self.original()
            self.assertIs(ladder, relay.get_session(SOURCE, 'unknown'))
            self.assertIs(original, self.original())
            self.assertEqual(len(relay.sessions), 2)
            ladder.last_access = 0
            relay.get_session(SOURCE + '?other', 'original')
            self.assertNotIn(ladder.key, relay.sessions)
            self.assertIs(original, self.original())
            self.assertEqual(len(relay.by_stream), 2)

    def test_handler_errors_and_types(self):
        s = self.original()
        handler = Mock()
        def request(name):
            handler.path = f'/hls/{s.key}/{name}'
            relay.Handler.do_GET(handler)
            return handler._send.call_args.args
        self.assertEqual(request('unknown.ts')[0], 404)
        s.last_access = 0
        code, playlist, kind = request('media.m3u8')
        self.assertEqual((code, kind), (200, 'application/vnd.apple.mpegurl'))
        self.assertGreater(s.last_access, 0)
        name = playlist.splitlines()[-1]
        self.fetch.side_effect = OSError()
        self.assertEqual(request(name)[0], 502)
        self.assertEqual(request('media.m3u8')[0], 502)
        self.fetch.side_effect = None
        self.fetch.return_value = b'data'
        self.assertEqual(request(name), (200, b'data', 'video/mp2t'))

    def test_bad_start_removed(self):
        for data in (b'bad', b'#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=123\n'):
            self.fetch.return_value = data
            with self.assertRaises(ValueError):
                self.original()
            self.assertFalse(relay.sessions)
            self.assertFalse(relay.by_stream)

    def test_master_endpoint_and_listing(self):
        handler = Mock()
        handler._auth_ok.return_value = True
        handler.path = '/api/live/master?' + urllib.parse.urlencode(
            {'stream': SOURCE, 'mode': 'original'})
        relay.Handler.do_GET(handler)
        code, body = handler._send.call_args.args
        self.assertEqual(code, 200)
        result = json.loads(body)
        self.assertEqual(result['master'], '/hls/' + result['key'] + '/master.m3u8')
        handler.path = '/api/live'
        relay.Handler.do_GET(handler)
        self.assertEqual(json.loads(handler._send.call_args.args[1])[0]['mode'], 'original')
        handler.path = result['master']
        handler._auth_ok.return_value = False
        relay.Handler.do_GET(handler)
        self.assertEqual(handler._send.call_args.args[0], 401)
        handler._auth_ok.return_value = True
        relay.Handler.do_GET(handler)
        self.assertIn('media.m3u8', handler._send.call_args.args[1])
