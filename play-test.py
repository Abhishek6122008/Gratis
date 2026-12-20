"""Black-box checks against the isolated smoke container."""
import json
import sys
import time
import urllib.error
import urllib.request

base, origin = sys.argv[1:]


def post(body, expected=200, source=origin):
    time.sleep(.55)
    request = urllib.request.Request(base + '/play', body.encode(),
                                     {'Origin': source, 'Content-Type': 'text/plain'})
    try:
        with urllib.request.urlopen(request, timeout=10) as response:
            assert expected == response.status
            assert response.headers['Access-Control-Allow-Origin'] == origin
            assert response.headers['Cache-Control'] == 'no-store'
            return response.read().decode()
    except urllib.error.HTTPError as error:
        assert error.code == expected, (error.code, expected)


post('- bad', 403, 'https://evil.example')
post('x' * 161, 400)
post('- FLUSHALL', 400)
post('- GET a\r\nPING', 400)
post('- SET a ' + 'a' * 65, 400)
post('- EXPIRE a 121', 400)
post('unknown GET a', 410)
token, reply, row = post('- SET a 41').splitlines()
assert reply == '+OK' and row.startswith('a 41 ')
assert post('- GET a').splitlines()[1] == '$-1'
assert post(token + ' INCR a').splitlines()[1] == ':42'
assert post(token + ' GET a').splitlines()[1] == '42'
assert post(token + ' EXPIRE a 2').splitlines()[1] == ':1'
assert post(token + ' TTL a').splitlines()[1] in (':1', ':2')
time.sleep(1.6)
assert post(token + ' TTL a').splitlines()[1] == ':-2'
for i in range(12):
    post(f'{token} SET k{i} 1')
post(token + ' SET extra 1', 400)
assert post(token + ' DEL k0').splitlines()[1] == ':1'
