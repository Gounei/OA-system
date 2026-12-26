// 仅针对使用独立数据库和 Redis 的本机演示实例。脚本会创建并审批、撤回测试单。
const assert = require('node:assert/strict');
const { chromium } = require('playwright-core');
const baseURL = process.env.OA_E2E_URL;
assert.match(baseURL || '', /^http:\/\/127\.0\.0\.1:\d+$/);
assert.notEqual(new URL(baseURL).port, '8090', '不能在日常开发实例上运行写入测试');
const errors = [];
const title = '浏览器审批回归 ' + Date.now();

async function login(browser, username, password) {
    const page = await browser.newPage({ baseURL, viewport: { width: 1440, height: 900 } });
    page.setDefaultTimeout(6500);
    page.on('pageerror', error => errors.push(error.message));
    page.on('response', r => {
        if (r.status() >= 400) errors.push(r.status() + ' ' + r.url());
    });
    await page.goto('/login');
    await page.fill('#username', username);
    await page.fill('#password', password);
    await page.click('.login-submit');
    await page.waitForURL('**/dashboard');
    return page;
}

async function submit(page, description) {
    await page.goto('/applications/new/expense');
    assert.match(await page.inputValue('[name=submissionId]'), /^[a-f0-9-]{36}$/);
    await page.fill('#title', description);
    await page.fill('#reason', '测试用报销，仅写入隔离库');
    await page.fill('#amount', '35.60');
    await page.click('[data-application] button[type=submit]');
    await page.waitForURL(/\/applications\/\d+$/);
    return new URL(page.url()).pathname;
}

async function approve(page, path) {
    await page.goto(path);
    await page.fill('#comment', '核验通过');
    await page.click('#decision button[value=approve]');
    await page.locator('.flash-success').waitFor();
}

async function check(browser) {
    const [owner, manager, finance, admin] = await Promise.all([
        login(browser, 'zhangwei', '123456'), login(browser, 'manager', 'manager123'),
        login(browser, 'finance', 'finance123'), login(browser, 'admin', 'admin123')
    ]);
    assert.equal(await owner.locator('.scope').innerText(), '仅本人');
    assert.equal(await manager.locator('.scope').innerText(), '仅本人');
    assert.equal(await finance.locator('.scope').innerText(), '全公司');
    assert.equal(await finance.locator('a[href="/employees"]').count(), 0);
    const count = kind => manager.locator('[data-' + kind + '-count]').first().innerText().then(Number);
    const before = { unread: await count('unread'), pending: await count('pending') };
    const path = await submit(owner, title);
    await manager.bringToFront();
    const poll = manager.waitForResponse(r => new URL(r.url()).pathname === '/api/notifications/unread-count', {timeout: 40000});

    await admin.goto('/departments');
    await admin.locator('.dept-actions a').first().click();
    assert.ok(await admin.locator('#delegateId').count());
    await admin.goto('/workflow');
    await admin.goto('/admin/cache');
    await admin.goto('/employees');
    await owner.setViewportSize({width: 375, height: 812});
    for (const [slug, end, limit] of [['leave', '20280101', 365], ['trip', '20270630', 180]]) {
        await owner.goto('/applications/new/' + slug);
        await owner.locator('#startDate').pressSequentially('20270101');
        await owner.locator('#endDate').pressSequentially(end);
        await owner.locator('#endDate').press('Tab');
        assert.equal(await owner.$eval('#endDate', e => e.validity.valid), false);
        assert.match(await owner.locator('.request-period .field-error:visible').innerText(), new RegExp(limit + ' 天'));
        assert.equal(await owner.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true);
    }
    assert.equal((await poll).status(), 200);
    await manager.locator('.pending-row').filter({hasText: title}).waitFor();
    assert.equal(await count('unread'), before.unread + 1);
    assert.equal(await count('pending'), before.pending + 1);
    await approve(manager, path);
    await approve(finance, path);
    await owner.goto(path);
    assert.match(await owner.locator('main').innerText(), /已通过/);

    await finance.goto('/dashboard');
    await manager.goto('/dashboard');
    assert.match(await finance.locator('.figures').innerText(), /35\.60/);
    assert.doesNotMatch(await manager.locator('.chart-foot').innerText(), /35\.60/);

    const withdrawn = title + ' 撤回';
    const other = await submit(owner, withdrawn);
    assert.notEqual(path, other);
    await owner.click('.withdraw-box button');
    await owner.click('#confirmDialog button[value=confirm]');
    await owner.locator('.flash-success').filter({hasText: '申请已撤回'}).waitFor();
    await manager.goto('/notifications');
    const closed = manager.locator('.notification-item').filter({hasText: withdrawn});
    assert.match(await closed.innerText(), /已撤回/);
    assert.equal(await closed.locator('a, .unread-dot').count(), 0);
    // 在两次轮询间撤回 A 并新增 B，总数相同也要替换工作台列表。
    const oldTitle = title + ' 旧任务';
    const newTitle = title + ' 新任务';
    await submit(owner, oldTitle);
    await manager.goto('/dashboard');
    await manager.locator('.pending-row').filter({hasText: oldTitle}).waitFor();
    const sameCount = await count('pending');
    await owner.click('.withdraw-box button');
    await owner.click('#confirmDialog button[value=confirm]');
    await owner.locator('.flash-success').filter({hasText: '申请已撤回'}).waitFor();
    await submit(owner, newTitle);
    await manager.bringToFront();
    await manager.evaluate(() => document.dispatchEvent(new Event('visibilitychange')));
    await manager.locator('.pending-row').filter({hasText: newTitle}).waitFor();
    assert.equal(await manager.locator('.pending-row').filter({hasText: oldTitle}).count(), 0);
    assert.equal(await count('pending'), sameCount);
    assert.deepEqual(errors, []);
    console.log('PASS 角色汇总、日期边界、角标与列表轮询、经理及财务审批、撤回提醒');
}

(async () => {
    const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || undefined,
        channel: process.env.CHROME_PATH ? undefined : 'chrome', headless: true });
    try { await check(browser); } finally { await browser.close(); }
})().catch(error => { console.error(error, errors); process.exitCode = 1; });
