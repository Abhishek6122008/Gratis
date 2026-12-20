import { chromium } from 'playwright-core';
import assert from 'node:assert/strict';

const origin = 'https://demo.test/';
const browser = await chromium.launch({executablePath:process.env.CHROME});
try {
    const page = await browser.newPage({viewport:{width:360,height:740}});
    await page.route(origin + '**', route => route.fulfill({
        path:'public/' + (route.request().url().slice(origin.length) || 'index.html')
    }));
    let attempts = 0;
    await page.route('**/play', route => {
        attempts++;
        if (attempts === 3) return route.abort();
        return route.fulfill({status:attempts === 1 ? 429 : 410,
            headers:{'Access-Control-Allow-Origin':'*'}});
    });
    await page.goto(origin);
    await page.locator('#tour-start').click();
    const next = page.locator('#tour-next');
    await next.click();
    for (const expected of [/rate limit/, /expired/, /outcome unknown/]) {
        await page.locator('#tour-action').click();
        await page.locator('#tour-status').filter({hasText:expected}).waitFor({timeout:5000});
        assert(await next.isDisabled());
    }
    assert.equal(attempts,3);
    await page.locator('#tour-restart').click();
    assert.match(await page.locator('#tour-count').innerText(), /STEP 1 /);
    await page.keyboard.press('Escape');
    assert.equal(await page.evaluate(() => document.activeElement.id), 'tour-start');
} finally {
    await browser.close();
}
