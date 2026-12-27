// TC34、TC35 共用两张真实请假单。只在 BrowserTests 每组重建的本机 H2 库上运行。
const assert = require('node:assert/strict');
const {chromium} = require('playwright-core');
const baseURL = process.env.OA_E2E_URL;
assert.match(baseURL || '', /^http:\/\/127\.0\.0\.1:\d+$/);
assert.ok(![8090, 8091, 8092, 8093, 18099].includes(Number(new URL(baseURL).port)));

const errors = [];
const countPath = '/api/notifications/unread-count';
const tag = '验收请假' + Date.now();
const viewport = width => ({width, height: width === 390 ? 844 : 800});

async function login(browser, username, password) {
    const page = await browser.newPage({baseURL, viewport: viewport(1280)});
    page.setDefaultTimeout(9000);
    page.on('pageerror', e => errors.push(e.message));
    await page.goto('/login');
    await page.fill('#username', username);
    await page.fill('#password', password);
    await page.click('.login-submit');
    await page.waitForURL('**/dashboard');
    return page;
}

async function action(page, selector) {
    const button = page.locator(selector);
    await button.click({trial: true});
    assert.ok(await button.evaluate(el => {
        const r = el.getBoundingClientRect();
        return r.left >= 0 && r.right <= innerWidth && r.top >= 0 && r.bottom <= innerHeight &&
            el.contains(document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2));
    }), selector + ' 应完整可见且中心无遮挡');
    await button.click();
}

async function leave(employee, manager, width, year) {
    const title = tag + '-' + width;
    const reason = '申请三天事假，工作交接已安排';
    await employee.setViewportSize(viewport(width));
    await manager.setViewportSize(viewport(width));
    await employee.goto('/applications/new/leave');
    await employee.fill('#title', title);
    await employee.fill('#reason', reason);
    const start = employee.locator('#startDate');
    await start.pressSequentially(year + '0230');
    await start.press('Tab');
    assert.equal(await start.evaluate(el => el.validity.valid), false);
    assert.match(await employee.innerText('.request-period .field-error:visible'), /有效日期/);
    await start.selectText();
    await start.pressSequentially(year + '0417');
    await start.press('Tab');
    assert.equal(await start.inputValue(), year + '-04-17');
    assert.equal(await start.evaluate(el => el.validity.valid), true);
    await employee.click('input[aria-label="选择结束日期"]');
    const month = employee.locator('.oa-calendar.-active-');
    await month.locator('[data-date="19"][data-month="3"][data-year="' + year + '"]').click();
    await employee.waitForFunction(expected => document.querySelector('#endDate').value === expected, year + '-04-19');
    await employee.locator('.request-period .field-error:visible').waitFor({state: 'hidden'});
    assert.equal(await employee.inputValue('#endDate'), year + '-04-19');
    assert.match(await employee.innerText('#duration'), /共 3 天/);
    assert.equal(await employee.inputValue('#title'), title);
    assert.equal(await employee.inputValue('#reason'), reason);
    assert.ok(await employee.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    await action(employee, '[data-application] button[type=submit]');
    await employee.waitForURL(/\/applications\/\d+$/);
    const path = new URL(employee.url()).pathname;
    await manager.goto(path);
    assert.equal(await manager.innerText('#overview h1'), title);
    assert.match(await manager.innerText('#overview .detail-hero-amount'), /3\s*天/);
    await manager.fill('#comment', '同意，交接已确认');
    await action(manager, '#decision button[value=approve]');
    await manager.locator('.flash-success').waitFor();
    return path;
}

async function counts(hr, other, mobile, desktop) {
    // 仅虚拟化甲的浏览器时钟，另一位人事和服务端均使用真实时间。
    await hr.clock.install();
    await hr.goto('/approvals?selected=' + desktop.split('/').pop() + '&keyword=' + encodeURIComponent(tag));
    const comment = '交接已核实，同意按事假办理';
    await hr.fill('.reader-tools #comment', comment);
    const oldCount = Number(await hr.innerText('[data-pending-count]'));
    const oldUnread = await hr.innerText('[data-unread-badge]');
    assert.ok(oldCount >= 2);
    await hr.clock.pauseAt(new Date(Date.now() + 2000));
    await hr.evaluate(() => {
        Object.defineProperty(document, 'hidden', {value: true, configurable: true});
        document.dispatchEvent(new Event('visibilitychange'));
    });
    await other.setViewportSize(viewport(390));
    await other.goto(mobile);
    await other.fill('#comment', '人事手机复核');
    await action(other, '#decision button[value=approve]');
    await other.locator('.flash-success').waitFor();

    const actual = await hr.request.get('/approvals');
    assert.equal(actual.status(), 200);
    const fresh = await hr.evaluate(html => {
        const doc = new DOMParser().parseFromString(html, 'text/html');
        return Number(doc.querySelector('[data-pending-count]').textContent);
    }, await actual.text());
    assert.equal(fresh, oldCount - 1);
    await hr.route(countPath, route => route.fulfill({status: 503, body: 'unavailable'}), {times: 1});
    const failed = hr.waitForResponse(r => new URL(r.url()).pathname === countPath);
    await hr.evaluate(() => {
        delete document.hidden;
        document.dispatchEvent(new Event('visibilitychange'));
    });
    const failure = await failed;
    assert.equal(failure.status(), 503);
    await failure.finished();
    const check = async n => {
        assert.equal(await hr.inputValue('#comment'), comment);
        assert.equal(await hr.innerText('[data-pending-count]'), String(n));
        const badges = await hr.locator('[data-pending-badge]').allTextContents();
        assert.ok(badges.length && badges.every(v => v === String(n)));
    };
    await check(oldCount);
    assert.equal(await hr.innerText('[data-unread-badge]'), oldUnread);
    // 随后的两次定时刷新均经过真实接口，页内意见与选中单据应保持不变。
    for (let round = 0; round < 2; round++) {
        const retry = hr.waitForResponse(r => new URL(r.url()).pathname === countPath);
        await hr.clock.fastForward(30000);
        const response = await retry;
        assert.equal(response.status(), 200);
        const counts = await response.json();
        assert.equal(counts.pending, fresh);
        await hr.locator('[data-list-changed]:visible').waitFor();
        await check(fresh);
        assert.equal(await hr.innerText('[data-unread-badge]'), String(counts.unread));
        const id = await hr.inputValue('.reader-tools input[name=applicationId]');
        assert.equal('/applications/' + id, desktop);
    }
    await hr.clock.resume();
    console.log('PASS TC34 人事会话切回时 503 保留待办与意见，两轮 30 秒刷新与新列表一致');
    await action(hr, '.reader-tools button[value=approve]');
    await hr.locator('.task-link[data-id="' + desktop.split('/').pop() + '"]').waitFor({state: 'detached'});
    return comment;
}

(async () => {
    const browser = await chromium.launch({executablePath: process.env.CHROME_PATH || undefined,
        channel: process.env.CHROME_PATH ? undefined : 'chrome'});
    try {
        const [employee, manager, hr, other] = await Promise.all([
            login(browser, 'zhangwei', '123456'), login(browser, 'manager', 'manager123'),
            login(browser, 'hr', 'hr123'), login(browser, 'hr2', 'hr123')
        ]);
        const year = new Date().getFullYear() + 1;
        const mobile = await leave(employee, manager, 390, year);
        const desktop = await leave(employee, manager, 1280, year + 1);
        const comment = await counts(hr, other, mobile, desktop);
        for (const [path, width, review] of [[mobile, 390, '人事手机复核'], [desktop, 1280, comment]]) {
            await employee.setViewportSize(viewport(width));
            await employee.goto(path);
            assert.equal(await employee.innerText('#overview .status-label'), '已通过');
            assert.ok((await employee.innerText('[data-document]')).includes(review));
        }
        assert.deepEqual(errors, []);
        console.log('PASS TC35 390 和 1280 宽度下键入、非法日期纠错、日历选日、三天请假与两级审批');
    } finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });
