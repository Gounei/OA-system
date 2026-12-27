// 只在可丢弃的独立演示实例上运行。验证浏览器确实复用导航节点，而非仅观察 URL 变化。
const assert = require('node:assert/strict');
const {chromium} = require('playwright-core');
const baseURL = process.env.OA_E2E_URL || '';
assert.match(baseURL, /^http:\/\/127\.0\.0\.1:\d+$/);
assert.notEqual(new URL(baseURL).port, '8090');

async function check(browser, username, password) {
    const page = await browser.newPage({baseURL, viewport: {width: 1360, height: 800}});
    page.setDefaultTimeout(9000);
    const errors = [], docs = [];
    page.on('pageerror', e => errors.push(e.message));
    page.on('console', m => { if (m.type() === 'error' && m.text().includes('页面更新失败')) errors.push(m.text()); });
    await page.goto('/login');
    await page.fill('#username', username);
    await page.fill('#password', password);
    await page.click('.login-submit');
    await page.waitForURL('**/dashboard');
    if (username === 'admin') {
        assert.equal(await page.locator('[src*="/tom-select/"], [href*="/tom-select/"]').count(), 0);
        const script = await page.locator('script[src^="/js/navigation-"]').getAttribute('src');
        assert.match(script, /^\/js\/navigation-[0-9a-f]{32}\.js$/);
        const asset = await page.request.get(script);
        assert.equal(asset.status(), 200);
        assert.match(asset.headers()['cache-control'], /immutable/);
        assert.match((await page.request.get('/js/navigation.js')).headers()['cache-control'], /no-cache/);
        assert.match((await page.request.get('/dashboard')).headers()['cache-control'], /no-store/);
    }
    await page.evaluate(() => {
        window.testShell = ['#sidebar', '.topbar', '#menuToggle'].map(s => document.querySelector(s));
    });
    page.on('request', r => { if (r.isNavigationRequest()) docs.push(r.url()); });
    const nav = path => '#sidebar a.nav-link[href="' + path + '"]';
    async function visit(path, selector = nav(path)) {
        await page.locator(selector).first().click();
        await page.waitForURL(url => url.pathname === path);
        await page.waitForSelector('html:not(.navigating) main');
        assert.ok(await page.evaluate(() => window.testShell?.every(n => n.isConnected)), path);
        assert.equal(await page.locator('main').count(), 1);
        assert.equal(await page.locator('#confirmDialog').count(), 1);
        assert.equal(await page.locator('.main-area[inert]').count(), 0);
        assert.deepEqual(errors, []);
    }

    await visit('/tasks');
    assert.ok(await page.locator('#due').evaluate(el => !!el.tomselect));
    await page.fill('.work-search input', '季度核对 ' + username);
    await page.press('.work-search input', 'Enter');
    await page.waitForURL(url => url.searchParams.get('keyword') === '季度核对 ' + username);
    await visit('/contacts');
    await page.goBack();
    await page.waitForSelector('.work-search input');
    assert.equal(await page.inputValue('.work-search input'), '季度核对 ' + username);
    await page.goForward();
    await page.waitForSelector('.directory-search');
    await page.fill('.directory-search input[type=search]', '张伟');
    await page.click('.directory-search button[type=submit]');
    await page.waitForURL(url => url.searchParams.get('keyword') === '张伟');
    await visit('/applications/new', '#sidebar .new-request');
    await visit('/applications/new/leave', '.directory-row[href="/applications/new/leave"]');
    await page.locator('#startDate').pressSequentially('20280516');
    assert.equal(await page.inputValue('#startDate'), '2028-05-16');
    await page.click('.request-page button[type=submit].btn-primary');
    await page.waitForSelector('.field-error:not([hidden])');
    await page.click(nav('/applications'));
    await page.click('#discardApplication [value=cancel]');
    assert.equal(await page.inputValue('#startDate'), '2028-05-16');
    await page.click(nav('/applications'));
    await visit('/applications', '#discardApplication [value=discard]');
    await visit('/tasks');
    assert.equal(await page.locator('#due').evaluate(select => !!select.tomselect), true);
    await page.click('#menuToggle');
    await page.waitForSelector('body.sidebar-folded');
    await visit('/notifications', '.topbar a[href="/notifications"]');
    assert.ok(await page.locator('body.sidebar-folded').count());
    await page.click('#menuToggle');
    if (username === 'admin') {
        await page.locator('.mail-tabs a[href*="scope=received"]').click();
        await page.waitForURL(url => url.searchParams.get('scope') === 'received');
        const count = page.waitForResponse('**/api/notifications/unread-count');
        await page.evaluate(() => document.dispatchEvent(new Event('visibilitychange')));
        await (await count).finished();
        assert.ok(await page.locator('[data-list-changed]').isHidden());
        await page.locator('.mail-tabs a[href="/notifications"]').click();
        await page.waitForURL(baseURL + '/notifications');
        await page.locator('select[name=state]').evaluate(s => s.tomselect.setValue('unread'));
        await page.fill('.mail-filters input[name=keyword]', '无结果筛选回归' + Date.now());
        await page.click('.mail-filters button[type=submit]');
        await page.locator('.empty-state a').filter({hasText: '清除筛选'}).click();
        await page.waitForURL(baseURL + '/notifications');
        assert.equal(await page.inputValue('.mail-filters select[name=state]'), 'all');
    }
    await visit('/calendar');
    await visit('/todos');
    await visit('/dashboard');
    if (username === 'finance') await visit('/payments');
    if (['admin','hr'].includes(username)) {
        await visit('/manage', '#sidebar .manage-link');
        await visit('/employees');
        await visit('/departments');
        if (username === 'admin') {
            await visit('/admin/security');
            const toggle = page.locator('.watermark-setting [role=switch]');
            const initial = await toggle.getAttribute('aria-checked');
            const el = await toggle.elementHandle();
            const requests = [];
            page.on('request', r => { if (r.url().includes('/chat-watermark')) requests.push(r.method()); });
            for (const value of [String(initial !== 'true'), initial]) {
                await toggle.evaluate(button => { button.click(); button.click(); });
                await page.waitForSelector('.watermark-setting [aria-checked="' + value + '"]');
                assert.ok(await el.evaluate(button => button.isConnected));
            }
            assert.deepEqual(requests, ['POST', 'POST']);
            await page.route('**/chat-watermark?inline=true', route => route.abort(), {times: 1});
            await toggle.click();
            await page.locator('.flash-error').waitFor();
            assert.equal(await toggle.getAttribute('aria-checked'), initial);
            assert.equal(requests.length, 3, '失败的写操作不能被自动重试');
            assert.equal(await toggle.getAttribute('aria-busy'), null);
        }
        if (username === 'hr') {
            await visit('/delegations');
            await page.fill('#reason', '保留未提交的代理安排');
            await page.click('#sidebar .return-work');
            await page.waitForSelector('.flash-error');
            assert.equal(await page.inputValue('#reason'), '保留未提交的代理安排');
            await page.click('[data-discard]');
            await page.waitForSelector('[data-discard]', {state: 'hidden'});
        }
        await visit('/dashboard', '#sidebar .return-work');
    }
    if (username === 'zhangwei') {
        // 后点的入口必须获胜，迟到的上一页不能覆盖它。
        let finish;
        const delayed = new Promise(resolve => { finish = resolve; });
        await page.route('**/tasks', async route => {
            await delayed;
            await route.continue().catch(() => {});
        }, {times: 1});
        const started = page.waitForRequest('**/tasks');
        await page.click(nav('/tasks'));
        await started;
        await visit('/apps');
        finish();
        await page.click('#requestSearch');
        await page.fill('#requestSearch', '王芳');
        await page.press('#requestSearch', 'Enter');
        await page.waitForURL(url => url.pathname === '/search' && url.searchParams.get('q') === '王芳');
        await page.fill('#requestSearch', '尚未提交的关键词');
        await page.click('.search-categories a[href*="type=people"]');
        await page.waitForURL(url => url.searchParams.get('type') === 'people');
        assert.equal(await page.inputValue('#requestSearch'), '王芳');
        assert.equal(await page.inputValue('#searchTerm'), '王芳');
        await visit('/dashboard');
        await page.setViewportSize({width: 390, height: 844});
        await visit('/calendar', '.mobile-dock [href="/calendar"]');
        await page.click('#menuToggle');
        await visit('/contacts');
        assert.equal(await page.locator('body.sidebar-open').count(), 0);
        assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    }
    assert.deepEqual(docs, []);
    assert.deepEqual(errors, []);
    await page.close();
    console.log('PASS', username, '导航节点复用、搜索与历史、日期/校验组件、侧栏状态，整页导航 0 次');
}

(async () => {
    const browser = await chromium.launch(process.env.CHROME_PATH
        ? {executablePath: process.env.CHROME_PATH} : {channel: 'chrome'});
    try {
        for (const user of ['zhangwei', 'admin', 'manager', 'hr', 'finance']) {
            await check(browser, user, user === 'zhangwei' ? '123456' : user + '123');
        }
    } finally { await browser.close(); }
})().catch(e => {console.error(e); process.exitCode = 1;});
