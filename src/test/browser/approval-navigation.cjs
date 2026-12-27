// 只使用隔离的本机演示库。创建两份报销单和 11 段将来的代理安排。
const assert = require('node:assert/strict');
const { chromium } = require('playwright-core');
const baseURL = process.env.OA_E2E_URL;
assert.match(baseURL || '', /^http:\/\/127\.0\.0\.1:\d+$/);
assert.notEqual(new URL(baseURL).port, '8090', '不能在日常开发实例上运行写入测试');

const errors = [];
const tag = '审批导航' + Date.now();

async function login(browser, username, password) {
    const page = await browser.newPage({baseURL, viewport: {width: 1440, height: 900}});
    page.setDefaultTimeout(7500);
    page.on('pageerror', e => errors.push(e.message));
    page.on('response', r => { if (r.status() >= 400) errors.push(r.status() + ' ' + r.url()); });
    await page.goto('/login');
    await page.fill('#username', username);
    await page.fill('#password', password);
    await page.click('.login-submit');
    await page.waitForURL('**/dashboard');
    return page;
}

async function submit(owner, title) {
    await owner.goto('/applications/new/expense');
    await owner.fill('#title', title);
    await owner.fill('#reason', '出差期间报销交通费');
    await owner.fill('#amount', '67.89');
    await owner.click('[data-application] button[type=submit]');
    await owner.waitForURL(/\/applications\/\d+$/);
    return new URL(owner.url()).pathname.split('/').pop();
}

async function queue(owner, manager) {
    const title = tag + ' 甲';
    const first = await submit(owner, title);
    const second = await submit(owner, tag + ' 乙');
    await manager.setViewportSize({width: 390, height: 844});
    await manager.goto('/todos?kind=approval&sort=asc&q=' + encodeURIComponent(tag));
    await manager.locator('.todo-entry').filter({hasText: title}).click();
    await manager.waitForSelector('#overview');
    assert.equal(new URL(manager.url()).hash, '');
    assert.ok(await manager.locator('#overview h1').evaluate(e => e.getBoundingClientRect().bottom < innerHeight));
    await manager.click('.decision-link');
    assert.match(await manager.innerText('#decision'), /张伟.*67\.89/s);
    await manager.click('.back-link');
    await manager.waitForURL(url => url.pathname === '/todos');
    const params = new URL(manager.url()).searchParams;
    assert.equal(params.get('q'), tag);
    assert.equal(params.get('sort'), 'asc');
    assert.equal(params.get('kind'), 'approval');

    await manager.setViewportSize({width: 1440, height: 900});
    const context = new URLSearchParams({source: 'todos', kind: 'approval', q: tag, sort: 'asc'});
    await manager.goto('/approvals?selected=' + first + '&' + context);
    await manager.fill('.queue-search input[type=search]', title);
    await manager.click('.queue-search button');
    await manager.waitForURL(url => url.searchParams.get('keyword') === title);
    await manager.waitForSelector('.reader-tools form');
    for (const [key, value] of context) assert.equal(new URL(manager.url()).searchParams.get(key), value);
    await manager.click('[data-open-detail]');
    await manager.locator('.back-link').filter({hasText: '返回待办中心'}).click();
    await manager.waitForURL(url => url.pathname === '/todos');
    assert.equal(new URL(manager.url()).searchParams.get('q'), tag);
    assert.equal(new URL(manager.url()).searchParams.get('sort'), 'asc');

    await manager.goto('/approvals?selected=' + first + '&keyword=' + encodeURIComponent(tag));
    // 完整单据也有审批表单，异步返回时只等待队列内的预览表单。
    const wait = id => manager.locator('.reader-tools [data-decision-form] input[name="applicationId"][value="' + id + '"]')
        .waitFor({state: 'attached'});
    const select = async id => {
        await manager.click('.task-link[data-id="' + id + '"]');
        await wait(id);
    };
    await wait(first);
    await manager.fill('#comment', '第一份的独立意见');
    await select(second);
    assert.equal(await manager.inputValue('#comment'), '');
    await manager.fill('#comment', '第二份的独立意见');
    await select(first);
    assert.equal(await manager.inputValue('#comment'), '第一份的独立意见');
    assert.equal(await manager.locator('.reader [data-document]').count(), 1);
    assert.equal(await manager.locator('.reader .sidebar,.reader #copyForm').count(), 0);
    const previews = [];
    const trackPreview = request => {
        if (new URL(request.url()).pathname.endsWith('/preview')) previews.push(request.url());
    };
    manager.on('request', trackPreview);
    const topbar = await manager.locator('.topbar').elementHandle();
    const result = manager.waitForResponse(r => r.url().includes('/decide?inline=true'));
    await manager.click('.reader-tools button[value=approve]');
    const response = await result;
    assert.equal(response.status(), 200);
    assert.match(response.headers()['content-type'], /application\/json/);
    await wait(second);
    manager.off('request', trackPreview);
    assert.deepEqual(previews, [], '连续审批应在队列响应中复用下一单的预览');
    assert.ok(await topbar.evaluate(node => node.isConnected), '连续审批应保留顶栏');
    assert.equal(await manager.inputValue('#comment'), '第二份的独立意见');
    assert.equal(await manager.locator('.task-link[data-id="' + first + '"]').count(), 0);
    await manager.click('[data-open-detail]');
    await manager.locator('.back-link').filter({hasText: '返回待办审批'}).click();
    await wait(second);
    assert.equal(new URL(manager.url()).searchParams.get('keyword'), tag);
    assert.equal(new URL(manager.url()).searchParams.get('selected'), second);

    await manager.goto('/approvals/history');
    await manager.locator('.cell-title').filter({hasText: title}).first().click();
    await manager.locator('.back-link').filter({hasText: '返回审批记录'}).click();
    await manager.waitForURL(url => url.pathname === '/approvals/history');
    console.log('PASS 手机单据摘要、待办筛选、队列意见隔离、局部预览和连续审批、审批记录返回');
}

async function delegation(hr) {
    await hr.goto('/delegations');
    const options = await hr.locator('#pair option').evaluateAll(items => items.map(item => item.value).filter(Boolean));
    assert.ok(options.length > 1);
    const token = await hr.inputValue('.delegation-form input[name=_csrf]');
    const year = new Date().getFullYear() + 3;
    for (let i = 1; i <= 11; i++) {
        const date = year + '-01-' + String(i).padStart(2, '0');
        const result = await hr.request.post('/delegations', {
            form: {_csrf: token, pair: options[0], startDate: date, startTime: '09:00',
                endDate: date, endTime: '18:00', reason: tag + '代理' + i},
            maxRedirects: 0
        });
        assert.equal(result.status(), 302);
    }
    await hr.reload();
    const reason = tag + ' 待保存的新安排';
    await hr.locator('#pair').evaluate((el, key) => el.tomselect.setValue(key), options[1]);
    await hr.fill('#reason', reason);
    const verify = async () => {
        assert.equal(await hr.inputValue('#reason'), reason);
        assert.equal(await hr.inputValue('#pair'), options[1]);
    };
    await hr.locator('.delegation-log a').filter({hasText: '下一页'}).click();
    await hr.locator('.delegation-log a').filter({hasText: '上一页'}).waitFor();
    await verify();
    const row = hr.locator('.delegation-row').filter({hasText: tag}).first();
    await row.locator('button').click();
    await hr.click('#confirmDialog button[value=confirm]');
    await hr.locator('[data-revoked]').waitFor();
    await verify();
    await hr.locator('.delegation-log a').filter({hasText: '上一页'}).click();
    await hr.locator('.delegation-log a').filter({hasText: '下一页'}).waitFor();
    await verify();
    console.log('PASS 审批代理翻页、确认撤销、返回首页均保留新安排');
}

(async () => {
    const browser = await chromium.launch({executablePath: process.env.CHROME_PATH || undefined,
        channel: process.env.CHROME_PATH ? undefined : 'chrome'});
    try {
        const [owner, manager, hr] = await Promise.all([
            login(browser, 'zhangwei', '123456'), login(browser, 'manager', 'manager123'), login(browser, 'hr', 'hr123')
        ]);
        await queue(owner, manager);
        await delegation(hr);
        assert.deepEqual(errors, []);
    } finally { await browser.close(); }
})().catch(e => { console.error(e, errors); process.exitCode = 1; });
