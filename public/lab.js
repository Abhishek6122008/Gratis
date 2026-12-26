'use strict';
const $ = selector => document.querySelector(selector);
const statusLine = $('#status');
const input = $('input');
let token = '-', busy = false;
const commands = [];
let cursor = 0, draft = '';
input.onkeydown = event => {
    if (!['ArrowUp', 'ArrowDown'].includes(event.key) || !commands.length) return;
    event.preventDefault();
    if (cursor === commands.length) draft = input.value;
    cursor = Math.max(0, Math.min(commands.length, cursor + (event.key === 'ArrowUp' ? -1 : 1)));
    input.value = commands[cursor] ?? draft;
};

function logEvent(command, answer) {
    commands.push(command);
    if (commands.length > 60) commands.shift();
    cursor = commands.length;
    const log = $('#log');
    if (!log.querySelector('.command-result')) log.replaceChildren();
    const entry = document.createElement('span');
    const reply = document.createElement('b');
    reply.textContent = answer;
    entry.className = 'termline command-result';
    reply.className = 'response';
    entry.append('gratis › ' + command, reply);
    log.append(entry);
    if (log.children.length > 60) log.firstChild.remove();
    log.scrollTop = log.scrollHeight;
}

async function send(command, signal) {
    if (busy) return;
    busy = true;
    const started = performance.now();
    const enabled = [...document.querySelectorAll('#lab button:enabled')];
    enabled.forEach(b => b.disabled = true);
    statusLine.removeAttribute?.('data-error');
    statusLine.textContent = 'Sending…';
    const waking = setTimeout(() => {
        statusLine.textContent = 'Waiting for Render · waking can take two minutes…';
    }, 1500);
    let result;
    try {
        const response = await fetch(api + '/play', {
            method: 'POST', body: token + ' ' + command, credentials: 'omit',
            signal: signal ? AbortSignal.any([signal, AbortSignal.timeout(120000)]) : AbortSignal.timeout(120000), redirect: 'error'
        });
        if (!response.ok) {
            statusLine.setAttribute?.('data-error', '');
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
        statusLine.setAttribute?.('data-error', '');
        statusLine.textContent = 'Connection interrupted or waking · outcome unknown. Check before repeating a write.';
    } finally {
        clearTimeout(waking);
        enabled.forEach(b => b.disabled = false);
        busy = false;
    }
    if (result === undefined) return;
    try {
        render(result, command);
        return result;
    } catch {
        statusLine.setAttribute?.('data-error', '');
        statusLine.textContent = 'Unexpected reply. Check service version before repeating.';
    }
}

function render(result, command) {
    const [id, answer, ...rows] = result.split('\n');
    if (!answer || !/^[a-f0-9-]{36}$/.test(id)) throw Error("Invalid response");
    token = id;
    logEvent(command, answer);
    $('#count').textContent = rows.length + ' / 12 keys';
    $('#keys').replaceChildren();
    if (!rows.length) $('#keys').textContent = 'No keys';
    const buckets = [0, 0, 0, 0];
    for (const row of rows) {
        const [key, value, ttl, slot] = row.split(' ');
        buckets[slot % 4]++;
        const item = document.createElement('button');
        item.className = 'keyrow';
        const pair = document.createElement('span');
        const name = document.createElement('b');
        name.textContent = key;
        pair.append(name, ' = ' + value);
        const route = document.createElement('span');
        route.textContent = 'Slot ' + slot + ' / S' + slot % 4;
        item.append(pair, route);
        item.onclick = () => send('GET ' + key);
        const timer = document.createElement('small');
        timer.dataset.end = Date.now() + Number(ttl);
        const remaining = document.createElement('progress');
        remaining.max = Math.max(1, Number(ttl));
        remaining.setAttribute('aria-label', 'Time left since snapshot for ' + key);
        item.append(timer, remaining);
        $('#keys').append(item);
    }
    $('#slots').replaceChildren();
    buckets.forEach((count, index) => {
        const cell = document.createElement('div');
        cell.className = 'shard';
        cell.textContent = 'S' + index;
        const bar = document.createElement('progress');
        bar.setAttribute('aria-label', 'S' + index + ' · ' + count + ' keys');
        bar.max = Math.max(1, rows.length);
        bar.value = count;
        cell.append(bar, String(count));
        $('#slots').append(cell);
    });
    tick();
}
function tick() {
    document.querySelectorAll('[data-end]').forEach(timer => {
        const seconds = Math.ceil((timer.dataset.end - Date.now()) / 1000);
        timer.nextElementSibling.value = Math.max(0, timer.dataset.end - Date.now());
        timer.classList.toggle('warning', seconds <= 10);
        timer.textContent = seconds > 0 ? '~' + seconds + 's' : 'Expired? Click to check';
    });
}
setInterval(tick, 500);
$('form').onsubmit = event => {
    event.preventDefault();
    if (!input.value.trim()) return;
    const [op, ...args] = input.value.trim().split(/\s+/);
    send([op.toUpperCase(), ...args].join(' '));
};
document.querySelectorAll('#actions button').forEach(b => b.onclick = () => {
    input.value = b.dataset.cmd;
    send(input.value);
});
