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

async function checkWorkspace(owner, manager, finance) {
    const unique = Date.now();
    const subject = '杭州客户回访差旅报销';
    const invoice = 'HZ' + unique;
    const proof = { name: '差旅清单.pdf', mimeType: 'application/pdf', buffer: Buffer.from('%PDF-1.4\n%%EOF\n') };
    await owner.goto('/applications/new/expense');
    await owner.fill('#title', subject);
    await owner.click('#addLine');
    await owner.fill('[data-key=item]', '往返高铁');
    await owner.fill('[data-key=price]', '268.50');
    await owner.fill('[data-key=invoice]', invoice);
    await owner.click('#addLine');
    await owner.locator('[data-key=item]').last().fill('市内交通');
    await owner.locator('[data-key=price]').last().fill('46.08');
    assert.equal(await owner.inputValue('#amount'), '314.58');
    await owner.setInputFiles('#uploads', proof);
    await owner.click('#saveDraft');
    await owner.waitForURL('**/applications/drafts');
    await owner.locator('.draft-link').filter({ hasText: subject }).first().click();
    assert.equal(await owner.inputValue('#amount'), '314.58');
    assert.match(await owner.locator('.file-picker').innerText(), /差旅清单.pdf/);
    await owner.fill('#reason', '杭州客户现场回访，申请报销往返交通费。');
    await owner.click('[data-application] button[type=submit]');
    await owner.waitForURL(/\/applications\/\d+$/);
    const original = new URL(owner.url()).pathname;
    await owner.click('form[action$="/remind"] button');
    await owner.locator('.flash-success').waitFor();
    assert.ok(await owner.locator('form[action$="/remind"] button').isDisabled());
    await manager.goto('/approvals?keyword=' + encodeURIComponent(subject));
    await manager.locator('.task-link').filter({hasText: subject}).first().waitFor();
    await manager.goto(original);
    assert.match(await manager.locator('.detail-items').innerText(), /往返高铁/);
    assert.equal(await manager.locator('.attachments a').count(), 0);
    await approve(manager, original);
    await finance.goto(original);
    const [attachment] = await Promise.all([finance.waitForEvent('download'), finance.click('.attachments a')]);
    assert.equal(attachment.suggestedFilename(), proof.name);
    await finance.fill('#comment', '请补充出差日期');
    await finance.click('#decision button[value=return]');
    await finance.locator('.flash-success').waitFor();
    await owner.goto('/dashboard');
    await owner.locator('.corrections a').filter({ hasText: subject }).click();
    await owner.click('a[href$="/revise"]');
    assert.match(await owner.locator('.form-main').innerText(), /请补充出差日期/);
    assert.equal(await owner.inputValue('#amount'), '314.58');
    await owner.fill('#reason', '12 月 22 日杭州客户现场回访，申请报销往返交通费。');
    await owner.setInputFiles('#uploads', proof);
    await owner.click('[data-application] button[type=submit]');
    await owner.waitForURL(/\/applications\/\d+$/);
    const revised = new URL(owner.url()).pathname;
    assert.notEqual(revised, original);
    assert.match(await owner.locator('.business-summary').innerText(), /查看上一版/);
    await approve(manager, revised);
    await approve(finance, revised);
    await finance.goto('/payments');
    const row = finance.locator('.payment-row').filter({ hasText: subject }).first();
    await row.locator('[name=receipt]').fill('PAY-' + unique);
    await row.locator('button').click();
    await finance.click('#confirmDialog button[value=confirm]');
    await finance.waitForURL('**/payments?paid=true');
    assert.match(await finance.locator('.desk-list').innerText(), new RegExp('PAY-' + unique));
    await owner.goto(revised);
    assert.match(await owner.locator('.business-summary').innerText(), /已付款/);
    await owner.goto(original);
    assert.match(await owner.locator('.business-summary').innerText(), /新版申请/);
    await owner.goto('/applications/drafts');
    assert.equal(await owner.locator('.draft-link').filter({ hasText: subject }).count(), 0);

    await owner.goto('/calendar?date=2027-01-06');
    await owner.click('.day-agenda a[href*="/leave"]');
    assert.equal(await owner.inputValue('#startDate'), '2027-01-06');
    await owner.fill('#title', '调休安排');
    await owner.fill('#reason', '项目上线后调休一天');
    await owner.click('[data-application] button[type=submit]');
    await owner.waitForURL(/\/applications\/\d+$/);
    await owner.goto('/calendar?date=2027-01-06');
    assert.match(await owner.locator('.day-agenda').innerText(), /调休安排/);
    await owner.click('.day-agenda a[href*="/trip"]');
    await owner.locator('.conflict-hint').waitFor();
    for (const width of [375, 768, 1280]) {
        await owner.setViewportSize({ width, height: 844 });
        for (const url of ['/dashboard', '/calendar', revised, '/applications/new/procurement']) {
            await owner.goto(url);
            assert.ok(await owner.evaluate(() => document.documentElement.scrollWidth <= innerWidth), width + ' ' + url);
        }
    }
    console.log('PASS 草稿、明细、附件、催办、补正重提、付款登记、行程重叠与窄屏布局');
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
    await checkWorkspace(owner, manager, finance);
    assert.deepEqual(errors, []);
    console.log('PASS 角色汇总、日期边界、角标与列表轮询、经理及财务审批、撤回提醒');
}

(async () => {
    const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || undefined,
        channel: process.env.CHROME_PATH ? undefined : 'chrome', headless: true });
    try { await check(browser); } finally { await browser.close(); }
})().catch(error => { console.error(error, errors); process.exitCode = 1; });
