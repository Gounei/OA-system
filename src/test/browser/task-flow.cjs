// 在独立的演示库中创建和流转任务，不向外部系统发送消息。
const {chromium} = require('playwright-core');
const assert = require('node:assert/strict');
const baseURL = process.env.OA_E2E_URL || '';
assert.match(baseURL, /^http:\/\/127\.0\.0\.1:\d+$/);
assert.notEqual(new URL(baseURL).port, '8090');

async function run(browser) {
    const page = await browser.newPage({baseURL, viewport: {width: 1360, height: 880}});
    page.setDefaultTimeout(8000);
    const errors = [], reloads = [];
    page.on('pageerror', e => errors.push(e.message));
    page.on('response', r => { if (r.status() >= 500) errors.push(r.status() + ' ' + r.url()); });
    await page.goto('/login');
    await page.fill('#username', 'zhangwei');
    await page.fill('#password', '123456');
    await page.click('.login-submit');
    await page.waitForURL('**/dashboard');
    page.on('request', r => { if (r.isNavigationRequest()) reloads.push(r.url()); });
    await page.click('#sidebar [href="/tasks"]');
    await page.click('a[href="/tasks/new"]');
    await page.fill('#title', '核对华东区域交付清单');
    await page.fill('#details', '请逐项核对交付日期和验收人，标注待补充的材料。');
    const choose = name => page.locator('#assigneeId').evaluate((el, name) => {
        const option = [...el.options].find(o => o.textContent.includes(name));
        el.tomselect.setValue(option.value);
    }, name);
    await choose('周启航');
    await page.click('.work-editor button[type=submit]');
    const steps = page.locator('#taskSteps > li');
    const verify = async (...kinds) => {
        await page.waitForFunction(expected => {
            const list = document.querySelectorAll('#taskSteps > li');
            return list.length === expected.length && list[expected.length - 1].dataset.kind === expected.at(-1);
        }, kinds);
        assert.deepEqual(await steps.evaluateAll(list => list.map(step => step.dataset.kind)), kinds);
        assert.equal(await page.locator('#taskSteps [aria-current=step]').count(), 1);
        assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    };
    await verify('create', 'current');
    assert.match(await steps.last().innerText(), /周启航/);
    await page.click('.work-adjust summary');
    await choose('张伟');
    await page.click('button[value=assign]');
    await verify('create', 'transfer', 'current');
    await page.click('button[value=start]');
    await verify('create', 'transfer', 'start', 'current');
    await page.click('#taskSteps [data-kind=transfer] button');
    assert.match(await page.innerText('#stepInfo'), /周启航 → 张伟/);
    await page.keyboard.press('Escape');
    assert.ok(await page.isHidden('#stepInfo'));
    await page.fill('textarea[name=note]', '核对进度记录，非状态变更');
    await page.click('button[value=comment]');
    await page.locator('.work-history article').filter({hasText: '核对进度记录'}).waitFor();
    await verify('create', 'transfer', 'start', 'current');
    await page.click('button[value=complete]');
    await verify('create', 'transfer', 'start', 'complete');
    await page.click('button[value=reopen]');
    await verify('create', 'transfer', 'start', 'complete', 'reopen', 'current');
    await page.setViewportSize({width: 360, height: 800});
    await page.click('button[value=cancel]');
    await page.click('#confirmDialog [value=confirm]');
    await verify('create', 'transfer', 'start', 'complete', 'reopen', 'cancel');
    await page.click('[aria-label="查看较早节点"]');
    await page.waitForFunction(() => !document.querySelector('[aria-label="查看较新节点"]').disabled);
    await page.locator('#taskSteps button').first().press('End');
    assert.equal(await page.locator('#taskSteps button:focus strong').innerText(), '取消任务');
    assert.deepEqual(reloads, []);
    assert.deepEqual(errors, []);
    console.log('PASS 任务流转图、操作详情、进展隔离、重开和取消、窄屏与键盘', page.url());
}

(async () => {
    const browser = await chromium.launch(process.env.CHROME_PATH
        ? {executablePath: process.env.CHROME_PATH} : {channel: 'chrome'});
    try { await run(browser); } finally { await browser.close(); }
})().catch(e => { console.error(e); process.exitCode = 1; });
