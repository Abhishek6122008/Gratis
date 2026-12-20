'use strict';
const $ = selector => document.querySelector(selector);
const statusLine = $('#status');
const input = $('input');
let token = '-', busy = false;
const historyLines = [];
function logEvent(line) {
    historyLines.unshift(new Date().toLocaleTimeString() + '  ' + line);
    historyLines.length = Math.min(historyLines.length, 60);
    $('#log').textContent = historyLines.join('\n');
    $('#log').scrollTop = 0;
}

async function send(command) {
    if (busy) return;
    busy = true;
    const started = performance.now();
    const enabled = [...document.querySelectorAll('#lab button:enabled')];
    enabled.forEach(b => b.disabled = true);
    statusLine.textContent = 'Sending…';
    const waking = setTimeout(() => {
        statusLine.textContent = 'Waiting for Render · waking can take two minutes…';
    }, 1500);
    let result;
    try {
        const response = await fetch(api + '/play', {
            method: 'POST', body: token + ' ' + command, credentials: 'omit',
            signal: AbortSignal.timeout(120000), redirect: 'error'
        });
        if (!response.ok) {
            statusLine.textContent = ({
                400: 'Check command, limits and arguments.',
                403: 'Origin blocked by the demo.',
                410: 'Session expired or capacity reached. Start a new session later.',
                429: 'Shared rate limit · wait a second and try again.'
            })[response.status] || 'Service unavailable · check state before repeating a write.';
            return;
        }
        result = await response.text();
        statusLine.textContent = 'HTTP round trip · ' + Math.round(performance.now() - started) + ' ms including server work';
        // Never retry an ambiguous write on a sleeping or disconnected service.
    } catch {
        statusLine.textContent = 'Connection interrupted or waking · outcome unknown. Check before repeating a write.';
    } finally {
        clearTimeout(waking);
        enabled.forEach(b => b.disabled = false);
        busy = false;
    }
    if (result) {
        try { render(result, command); }
        catch { statusLine.textContent = "Unexpected reply. Check service version before repeating."; }
    }
}

function render(result, command) {
    const [id, answer, ...rows] = result.split('\n');
    if (!answer || !/^[a-f0-9-]{36}$/.test(id)) throw Error("Invalid response");
    token = id;
    logEvent('› ' + command + '\n  ' + answer);
    $('#count').textContent = rows.length + ' / 12';
    $('#keys').replaceChildren();
    if (!rows.length) $('#keys').textContent = 'No keys';
    const buckets = [0, 0, 0, 0];
    for (const row of rows) {
        const [key, value, ttl, slot] = row.split(' ');
        buckets[slot % 4]++;
        const item = document.createElement('button');
        item.textContent = key + ' = ' + value + '  ·  slot ' + slot + '  ';
        item.onclick = () => send('GET ' + key);
        const timer = document.createElement('small');
        timer.dataset.end = Date.now() + Number(ttl);
        item.append(timer);
        $('#keys').append(item);
    }
    $('#slots').replaceChildren();
    buckets.forEach((count, index) => {
        const cell = document.createElement('span');
        cell.textContent = 'S' + index + ' · ' + count;
        const bar = document.createElement('progress');
        bar.max = Math.max(1, rows.length);
        bar.value = count;
        cell.append(bar);
        $('#slots').append(cell);
    });
    tick();
}
function tick() {
    document.querySelectorAll('[data-end]').forEach(timer => {
        const seconds = Math.ceil((timer.dataset.end - Date.now()) / 1000);
        timer.textContent = seconds > 0 ? '~' + seconds + 's' : 'Expired? Click to check';
    });
}
setInterval(tick, 500);
$('form').onsubmit = event => {
    event.preventDefault();
    const [op, ...args] = input.value.trim().split(/\s+/);
    send([op.toUpperCase(), ...args].join(' '));
};
document.querySelectorAll('#actions button').forEach(b => b.onclick = () => {
    input.value = b.textContent;
    send(input.value);
});
