import { chromium } from 'playwright-core';
import assert from 'node:assert/strict';

const origin = 'https://demo.test/';
const browser = await chromium.launch({executablePath:process.env.CHROME});
try {
    const page = await browser.newPage({viewport:{width:360,height:740}});
    await page.route(origin + '**', route => route.fulfill({
        path:'public/' + (route.request().url().slice(origin.length) || 'index.html')
    }));
    const failures = [
        [429, /rate limit/], [410, /expired/], [0, /outcome unknown/],
        [400, /Check command/], [403, /Origin blocked/],
        [503, /unavailable/], [200, /Unexpected reply/]
    ];
    let attempts = 0;
    await page.route('**/play', route => {
        const [status] = failures[attempts++];
        if (!status) return route.abort();
        return route.fulfill({status, body:'invalid reply',
            headers:{'Access-Control-Allow-Origin':'*'}});
    });
    await page.goto(origin);
    await page.locator('#tour-start').click();
    const next = page.locator('#tour-next');
    await next.click();
    for (const [, expected] of failures) {
        await page.locator('#tour-action').click();
        await page.locator('#tour-status').filter({hasText:expected}).waitFor({timeout:5000});
        assert(await next.isDisabled());
        assert(await page.locator('#tour-action').isEnabled());
    }
    assert.equal(attempts,failures.length);
    await page.locator('#tour-restart').click();
    assert.match(await page.locator('#tour-count').innerText(), /STEP 1 /);
    await page.keyboard.press('Escape');
    assert.equal(await page.evaluate(() => document.activeElement.id), 'tour-start');
} finally {
    await browser.close();
}
