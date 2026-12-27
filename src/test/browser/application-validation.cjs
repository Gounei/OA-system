// 使用独立演示库验证动态节点、金额合计、草稿回填和未保存保护，不发布审批流程。
const assert = require('node:assert/strict');
const {chromium} = require('playwright-core');
const baseURL = process.env.OA_E2E_URL || '';
assert.match(baseURL, /^http:\/\/127\.0\.0\.1:\d+$/);
assert.notEqual(new URL(baseURL).port, '8090');

async function check(page) {
    await page.goto('/login');
    await page.fill('#username', 'admin');
    await page.fill('#password', 'admin123');
    await page.click('.login-submit');
    await page.waitForURL('**/dashboard');

    await page.goto('/workflow/LEAVE/edit');
    const valid = selector => page.locator(selector).evaluate(field => field.validity.valid);
    const nodes = page.locator('#stepRows [data-route]');
    const route = (index, name) => nodes.nth(index).evaluate((field, value) => field.tomselect.setValue(value), name);
    await route(1, 'HIGH');
    assert.equal(await valid('#threshold'), false);
    await page.click('#trial');
    await page.locator('.route-threshold .field-error:visible').waitFor();
    for (const value of ['abc', '0', '1.5', '366']) {
        await page.fill('#threshold', value);
        assert.equal(await valid('#threshold'), false);
    }
    await page.fill('#threshold', '3');
    assert.equal(await valid('#threshold'), true);
    await route(0, 'HIGH');
    assert.equal(await valid('#threshold'), false);
    await route(0, 'BOTH');
    assert.equal(await valid('#threshold'), true);
    await page.click('#addStep');
    assert.equal(await nodes.last().inputValue(), 'BOTH');
    await page.locator('#stepRows [data-remove]').last().click();
    assert.deepEqual(await nodes.last().evaluate(field => Object.keys(field.tomselect.options)), ['BOTH', 'LOW', 'HIGH']);

    // 模拟旧标签页送来的配置。无效版本号保证即使校验回退也不会覆盖流程。
    async function legacy(steps) {
        await page.goto('/workflow/LEAVE/edit');
        await page.locator('#stepsText').evaluate((field, text) => {
            field.form.addEventListener('formdata', event => {
                event.formData.set('revision', '-1');
                event.formData.set('stepsText', text);
            }, {once: true});
        }, steps);
        await page.click('.form-main button[type=submit]');
        await page.waitForSelector('.form-main .section-note.danger');
    }
    await legacy('待补全|||');
    assert.equal(await page.inputValue('#stepsText'), '待补全|||');
    const empty = await page.locator('#stepRows select').evaluateAll(items => items.map(field => [
        field.value, field.validity.valueMissing, field.tomselect.control.dataset.placeholder
    ]));
    assert.deepEqual(empty, ['审批角色', '审批方式', '适用路径'].map(label => ['', true, '请选择' + label]));
    await legacy('待核对|HR|ANY|UNKNOWN');
    assert.ok(await page.isVisible('#stepsText'));
    assert.equal(await page.inputValue('#stepsText'), '待核对|HR|ANY|UNKNOWN');

    await page.goto('/applications/new');
    await page.click('.directory-row[href="/applications/new/procurement"]');
    await page.fill('#amount', '0');
    await page.click('#addLine');
    await page.fill('[data-key=item]', '测试明细');
    await page.fill('[data-key=quantity]', '100');
    await page.fill('[data-key=price]', '3');
    assert.equal(await page.inputValue('#amount'), '300.00');
    assert.equal(await page.locator('.form-field:has(#amount) .field-error:visible').count(), 0);
    for (const price of ['0', '1000000000']) {
        await page.fill('[data-key=price]', price);
        assert.equal(await valid('[data-key=price]'), false);
    }
    await page.fill('[data-key=quantity]', '1');
    assert.equal(await valid('[data-key=price]'), true);
    await page.click('.page-head a');
    await page.click('#discardApplication [value=cancel]');
    assert.equal(await page.inputValue('[data-key=quantity]'), '1');
    await page.goBack();
    await page.click('#discardApplication [value=discard]');
    await page.waitForSelector('.directory-row[href="/applications/new/expense"]');
    await page.click('.directory-row[href="/applications/new/expense"]');

    const title = '附件回填 ' + Date.now();
    await page.fill('#title', title);
    for (const value of ['1 2', '1e3', '12.345']) {
        await page.fill('#amount', value);
        await page.click('#saveDraft');
        assert.equal(await page.inputValue('#amount'), value);
        assert.equal(await valid('#amount'), false);
    }
    await page.fill('#amount', '');
    await page.setInputFiles('#uploads', {name: '测试附件.pdf', mimeType: 'application/pdf',
        buffer: Buffer.from('%PDF-1.4\n%%EOF\n')});
    const saveAndOpen = async () => {
        await page.click('#saveDraft');
        await page.waitForURL('**/applications/drafts');
        await page.locator('.draft-link').filter({hasText: title}).first().click();
        await page.waitForSelector('#uploads');
    };
    await saveAndOpen();
    await page.check('input[name=removed]');
    await page.fill('#reason', '测试报销明细校验');
    for (const item of ['高铁', '地铁']) {
        await page.click('#addLine');
        await page.locator('[data-key=item]').last().fill(item);
        await page.locator('[data-key=price]').last().fill('10');
        await page.locator('[data-key=invoice]').last().fill('OA1234');
    }
    await page.click('[data-application] button[type=submit]');
    await page.locator('.section-note.danger').filter({hasText: '重复票号'}).waitFor();
    assert.ok(await page.isChecked('input[name=removed]'));
    await page.click('.page-head a');
    await page.click('#discardApplication [value=cancel]');
    await page.locator('[data-key=invoice]').last().fill('OA1235');
    await saveAndOpen();
    assert.equal(await page.locator('input[name=removed]').count(), 0);
    assert.equal(await page.inputValue('#amount'), '20.00');
    await page.click('.page-head a');
    await page.waitForURL('**/applications/new');
    await page.setViewportSize({width: 390, height: 844});
    await page.click('.directory-row[href="/applications/new/leave"]');
    await page.fill('#title', '手机端临时申请');
    for (const action of ['cancel', 'discard']) {
        await page.click('#menuToggle');
        await page.click('#sidebar a.nav-link[href="/dashboard"]');
        await page.click('#discardApplication [value=' + action + ']');
        if (action === 'cancel') assert.equal(await page.inputValue('#title'), '手机端临时申请');
    }
    await page.waitForURL('**/dashboard');
}

(async () => {
    const browser = await chromium.launch(process.env.CHROME_PATH
        ? {executablePath: process.env.CHROME_PATH} : {channel: 'chrome'});
    try {
        const page = await browser.newPage({baseURL});
        const errors = [];
        page.setDefaultTimeout(6500);
        page.on('pageerror', err => errors.push(err.message));
        await check(page);
        assert.deepEqual(errors, []);
    } finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });
