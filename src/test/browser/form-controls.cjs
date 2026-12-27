// 切换后重新打开，检查用户实际看到的列表及表单值。只在独立的本机演示库运行。
const assert = require('node:assert/strict');
const {chromium} = require('playwright-core');
const baseURL = process.env.OA_E2E_URL || '';
assert.match(baseURL, /^http:\/\/127\.0\.0\.1:\d+$/);
assert.notEqual(new URL(baseURL).port, '8090');

async function options(page, selector) {
    await page.locator(selector + ' + .ts-wrapper .ts-control').click();
    const items = page.locator('.ts-dropdown:visible [data-selectable]');
    await items.first().waitFor();
    const rows = await items.evaluateAll(elements => elements.map(e => [e.dataset.value, e.textContent.trim()]));
    assert.ok(rows.every(([, label]) => label), selector + ' 存在无文字的选项');
    return rows.map(([value]) => value);
}

async function switchValues(page, selector, expected, choices) {
    for (const value of choices) {
        assert.deepEqual(await options(page, selector), expected, selector + ' 顺序变化或多出空项');
        await page.locator('.ts-dropdown:visible [data-value="' + value + '"]').click();
        const field = page.locator(selector);
        assert.equal(await field.inputValue(), value);
        assert.equal(await field.evaluate(s => s.name ? new FormData(s.form).get(s.name) : s.tomselect.getValue()), value);
    }
    assert.deepEqual(await options(page, selector), expected);
    await page.keyboard.press('Escape');
}

// 在返回 HTML 前重新打开下拉框，避免页面替换掩盖切换过程中插入的空行。
async function duringQuery(page, path, selector, expected) {
    await page.goto(path);
    const url = '**' + path + '?*';
    let resume;
    const held = new Promise(resolve => { resume = resolve; });
    await page.route(url, async route => { await held; await route.continue(); }, {times: 1});
    try {
        assert.deepEqual(await options(page, selector), expected);
        await page.locator('.ts-dropdown:visible [data-value="' + expected[1] + '"]').click();
        await page.waitForSelector('main[aria-busy=true]');
        assert.deepEqual(await options(page, selector), expected);
    } finally {
        resume();
    }
    await page.waitForURL(u => u.pathname === path && !!u.search);
    assert.equal(await page.inputValue(selector), expected[1]);
}

async function check(page) {
    await page.goto('/login');
    await page.fill('#username', 'admin');
    await page.fill('#password', 'admin123');
    await page.click('.login-submit');
    await page.waitForURL('**/dashboard');

    await page.goto('/workflow/LEAVE/edit');
    await page.click('#addStep');
    const row = '#stepRows .step-row:last-child ';
    await page.fill(row + 'input', '额外检查');
    await switchValues(page, row + 'select[data-route]', ['BOTH', 'LOW', 'HIGH'], ['LOW', 'BOTH', 'HIGH']);
    await switchValues(page, row + 'select[data-mode]', ['ANY', 'ALL'], ['ALL', 'ANY']);
    await page.click(row + 'button[data-move="-1"]');
    assert.match(await page.inputValue('#stepsText'), /^额外检查\|\|ANY\|HIGH$/m);
    await page.click('#stepRows .step-row:nth-last-child(2) button[data-remove]');
    assert.doesNotMatch(await page.inputValue('#stepsText'), /额外检查/);

    await page.goto('/contacts/new');
    await switchValues(page, '#direction', ['upstream', 'downstream'], ['downstream', 'upstream']);
    await switchValues(page, '#visibility', ['PRIVATE', 'DEPARTMENT', 'COMPANY'], ['COMPANY', 'DEPARTMENT', 'PRIVATE']);
    await page.goto('/notifications');
    await switchValues(page, 'select[name=state]', ['all', 'unread', 'read'], ['unread', 'read']);
    await page.setViewportSize({width: 390, height: 844});
    for (const [scope, states] of [['received', ['all', 'unread', 'pending', 'signed']], ['sent', ['all', 'active', 'withdrawn']]]) {
        await page.goto('/notifications?scope=' + scope);
        await switchValues(page, 'select[name=kind]', ['all', 'NOTICE', 'POLICY'], ['POLICY', 'NOTICE']);
        await switchValues(page, 'select[name=state]', states, [states[1], states[2]]);
    }
    await duringQuery(page, '/tasks', '#due', ['all', 'today', 'week', 'late']);
    await duringQuery(page, '/todos', '#todoSort', ['priority', 'asc', 'desc']);
    await page.goto('/employees');
    await switchValues(page, '#enabled', ['', 'true', 'false'], ['true', 'false', '']);
    await page.selectOption('#enabled', 'true', {force: true});
    assert.equal(await page.locator('#enabled + .ts-wrapper .item').innerText(), '启用');
    await page.locator('#enabled + .ts-wrapper .ts-control').focus();
    await page.keyboard.press('Enter');
    await page.locator('.ts-dropdown:visible [data-value="false"]').waitFor();
    await page.keyboard.press('ArrowDown');
    await page.keyboard.press('Enter');
    assert.equal(await page.inputValue('#enabled'), 'false');
    console.log('PASS 动态节点、联系人、通知筛选、慢网更新、明示空值与原生选择同步');

    for (const [slug, selector, invalid, label] of [
        ['trip', '[name="details.estimate"]', '12.345', '预估费用'],
        ['trip', '[name="details.estimate"]', '0.00', '预估费用'],
        ['seal', '[name="details.copies"]', '0', '用印份数'],
        ['expense', '[data-key=invoice]', 'ab', '票号'],
        ['expense', '[data-key=price]', '1.239', '金额'],
        ['procurement', '[data-key=quantity]', '-3', '数量'],
        ['procurement', '[data-key=price]', '-0.09', '单价']
    ]) {
        await page.goto('/applications/new/' + slug);
        if (selector.startsWith('[data-key')) await page.click('#addLine');
        const field = page.locator(selector);
        const error = page.locator('.form-field').filter({has: field}).locator('.field-error');
        await field.fill(invalid);
        await field.blur();
        assert.ok((await error.innerText()).includes(label));
        await field.fill('1234');
        assert.ok(await error.isHidden());
    }
    console.log('PASS 预估费用、用印份数、金额、票号、采购数量和单价的格式提示与纠正');
}

(async () => {
    const browser = await chromium.launch(process.env.CHROME_PATH
        ? {executablePath: process.env.CHROME_PATH} : {channel: 'chrome'});
    try {
        const page = await browser.newPage({baseURL, viewport: {width: 1360, height: 860}});
        page.setDefaultTimeout(7000);
        const errors = [];
        page.on('pageerror', e => errors.push(e.message));
        await check(page);
        assert.deepEqual(errors, []);
    } finally {
        await browser.close();
    }
})().catch(error => { console.error(error); process.exitCode = 1; });
