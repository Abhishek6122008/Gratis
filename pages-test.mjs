import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import vm from 'node:vm';

const button = {}, output = {};
let calls = 0;
const context = {
    document: {querySelector: selector => selector === 'button' ? button : output},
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
