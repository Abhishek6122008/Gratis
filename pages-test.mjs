import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import vm from 'node:vm';

const button = {}, output = {};
let calls = 0;
const context = {
    document: {querySelector: selector => selector === '#preview' ? button : output},
    AbortController, clearTimeout,
    setTimeout: (fn, ms) => setTimeout(fn, ms === 10000 ? 0 : ms),
    fetch: async url => {
        assert.equal(url, 'https://demo.onrender.com/demo');
        if (++calls === 1) throw Error('cold');
        return {ok: true, json: async () => ({result: 'ready'})};
    }
};
vm.runInNewContext(readFileSync('public/config.js', 'utf8') + readFileSync('public/demo.js', 'utf8'), context);
assert.equal(calls, 0);
const running = button.onclick();
assert.equal(button.disabled, true);
assert.match(output.textContent, /Waking/);
await running;
assert.equal(calls, 2);
assert.equal(output.textContent, 'ready');
context.fetch = async () => ({status: 429});
await button.onclick();
assert.match(output.textContent, /Try again/);
assert.equal(button.disabled, false);

// The interactive client must never retry ambiguous writes, even on a cold start.
const status = {}, field = {value: 'SET visits 41', valueAsNumber: 80};
const form = {};
let writes = 0, sent;
const client = {
    api: 'https://demo.onrender.com',
    document: {
        querySelector: selector => ({'#status': status, input: field, form})[selector],
        querySelectorAll: () => []
    },
    performance, AbortSignal, setTimeout, clearTimeout, setInterval: () => {},
    fetch: async (url, options) => {
        writes++;
        sent = {url, options};
        throw Error('cold');
    }
};
vm.runInNewContext(readFileSync('public/lab.js', 'utf8'), client);
assert.equal(writes, 0);
form.onsubmit({preventDefault() {}});
await new Promise(resolve => setImmediate(resolve));
assert.equal(writes, 1);
assert.match(status.textContent, /outcome unknown/);
assert.equal(sent.url, 'https://demo.onrender.com/play');
assert.equal(sent.options.method, 'POST');
assert.equal(sent.options.credentials, 'omit');
assert.match(sent.options.body, /^- (SET visits 41|PAY 80)$/);

field.value = '   ';
form.onsubmit({preventDefault() {}});
assert.equal(writes, 1, 'Whitespace-only commands should stay local');
