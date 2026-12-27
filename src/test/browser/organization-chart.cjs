// 仅在可丢弃的隔离演示库运行，层级测试会新建下级部门。
const {chromium} = require('playwright-core');
const assert = require('node:assert/strict');
const baseURL = process.env.OA_E2E_URL || '';
assert.match(baseURL, /^http:\/\/127\.0\.0\.1:\d+$/);
assert.notEqual(new URL(baseURL).port, '8090');

async function verify(browser, username, password) {
    const page = await browser.newPage({baseURL, viewport: {width: 1440, height: 900}});
    page.setDefaultTimeout(7000);
    const errors = [], loads = [];
    page.on('pageerror', error => errors.push(error.message));
    page.on('response', r => { if (r.status() >= 500) errors.push(r.url()); });
    await page.goto('/login');
    await page.fill('#username', username);
    await page.fill('#password', password);
    await page.click('.login-submit');
    await page.waitForURL('**/dashboard');
    page.on('request', r => { if (r.isNavigationRequest()) loads.push(r.url()); });
    await page.click('#sidebar a[href="/contacts"]');
    const list = page.locator('#orgList');
    const diagram = page.locator('#orgChart');
    const member = diagram.locator('.is-located [data-org-members]');
    const chart = '[data-org-view="chart"]';
    await list.waitFor();
    const search = list.locator('input[name="keyword"]');
    await search.fill('暂未提交的搜索');
    const original = await list.elementHandle();
    await page.click(chart);
    await diagram.waitFor();
    assert.equal(new URL(page.url()).searchParams.get('view'), 'chart');
    assert.equal(await diagram.locator('a[href^="/departments"], a[href^="/employees"]').count(), 0);
    assert.equal(await diagram.locator('.org-chart-card').count(), await list.locator('.unit-list a').count() - 1);
    await page.click('[data-org-toggle="company"]');
    assert.ok(await page.isHidden('#orgRoots'));
    await page.click('[data-org-mine]');
    await member.waitFor();
    const name = await diagram.locator('.is-located strong').innerText();
    assert.equal(await diagram.locator('[data-org-home] > .org-chart-card strong').innerText(), name);
    await page.goBack();
    await list.waitFor();
    assert.equal(await search.inputValue(), '暂未提交的搜索');
    assert.ok(await original.evaluate(el => el === document.getElementById('orgList')));
    await page.goForward();
    await member.waitFor();
    await member.click();
    await list.locator('.unit-leads strong').waitFor();
    assert.ok((await list.locator('.unit-leads strong').innerText()).endsWith(name));
    await page.goBack();
    await member.waitFor();
    await page.setViewportSize({width: 360, height: 800});
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    assert.ok(await diagram.locator('.org-chart-canvas').evaluate(el => el.scrollWidth <= el.clientWidth + 1));
    await page.click('a[href="/contacts?group=upstream"]');
    await page.waitForURL('**/contacts?group=upstream');
    assert.equal(await diagram.count(), 0);
    assert.equal(await page.locator(chart).count(), 0);
    if (['hr', 'admin'].includes(username)) {
        await page.setViewportSize({width: 1360, height: 820});
        await page.click('#sidebar [href="/manage"]');
        await page.click('#sidebar [href="/departments"]');
        await page.click(chart);
        await diagram.waitFor();
        await page.click('[data-org-mine]');
        assert.match(await member.getAttribute('href'), /^\/employees\?departmentId=\d+$/);
        assert.equal(await diagram.locator('.is-located a[href$="/edit"]').count(), 1);
        assert.equal(await diagram.locator('.is-located a[href^="/departments/new?parentId="]').count(), 1);
        await page.click('[data-org-view="list"]');
        await page.locator('.org-unit').first().waitFor();
    } else {
        assert.equal((await page.request.get('/departments?view=chart')).status(), 403);
    }
    assert.deepEqual(loads, []);
    assert.deepEqual(errors, []);
    console.log('PASS', username, '组织视图切换、权限、我的部门、直属成员、上下游隔离与返回恢复');
    await page.close();
}

async function hierarchy(browser) {
    const page = await browser.newPage({baseURL, viewport: {width: 1440, height: 900}});
    page.setDefaultTimeout(9000);
    await page.goto('/login');
    await page.fill('#username', 'admin');
    await page.fill('#password', 'admin123');
    await page.click('.login-submit');
    await page.waitForURL('**/dashboard');
    // 在数据库真实建立三级组织，验证服务端先序遍历、上下级连线和展示权限。
    const suffix = Date.now().toString(36);
    const create = async (parent, name, code) => {
        await page.goto('/departments/new');
        await page.fill('#name', name);
        await page.fill('#code', code + '_' + suffix);
        const pick = async (selector, value) => page.locator(selector).evaluate((field, value) => {
            const option = [...field.options].find(item => item.textContent.includes(value));
            field.tomselect.setValue(option.value);
        }, value);
        await pick('#parentId', parent);
        await pick('#managerId', '周启航');
        await page.click('.org-editor button[type=submit]');
        await page.waitForURL('**/departments');
        await page.locator('.org-unit .org-name a').filter({hasText: name}).last().waitFor();
    };
    const group = '交付中心 ' + suffix;
    const team = '华东项目组 ' + suffix;
    await create('技术部', group, 'DEL');
    await create(group, team, 'EAST');
    await create(group, '华南项目组 ' + suffix, 'SOUTH');
    await page.goto('/contacts?view=chart');
    const leaf = page.locator('#orgRoots > li > ul > li > ul > li > .org-chart-card').filter({hasText: team});
    await leaf.waitFor();
    const id = await leaf.evaluate(el => el.parentElement.dataset.orgId);
    const branch = page.locator('#orgRoots > li').filter({hasText: group})
        .locator(':scope > .org-chart-card .org-chart-expand');
    await branch.click();
    assert.ok(await leaf.isHidden());
    await page.locator('#orgLocate').evaluate((el, value) => el.tomselect.setValue(value), id);
    await leaf.waitFor();
    assert.ok(await leaf.evaluate(el => el.classList.contains('is-located')));
    assert.equal(await branch.getAttribute('aria-expanded'), 'true');
    await page.click('[data-org-all]');
    assert.ok(await leaf.isHidden());
    await page.click('[data-org-all]');
    await leaf.waitFor();
    for (const width of [1440, 1360, 1280, 768, 360]) {
        await page.setViewportSize({width, height: 800});
        assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
        assert.ok(await page.locator('.org-chart-canvas').evaluate(el => el.scrollWidth <= el.clientWidth + 1),
            `七个末级部门应适应 ${width}px 视口`);
        assert.ok(await leaf.evaluate(el => getComputedStyle(el.parentElement, '::after').borderLeftWidth === '1px'));
    }
    await page.close();
    console.log('PASS 组织层级、节点收起、定位跨层下级、全部展开和窄屏连线');
}

(async () => {
    const browser = await chromium.launch(process.env.CHROME_PATH
        ? {executablePath: process.env.CHROME_PATH} : {channel: 'chrome'});
    try {
        for (const role of [['zhangwei', '123456'], ['manager', 'manager123'], ['finance', 'finance123'],
            ['hr', 'hr123'], ['admin', 'admin123']]) await verify(browser, ...role);
        await hierarchy(browser);
    } finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });
