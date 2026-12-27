// 对本机隔离演示库运行。每次新建两个临时账号，完成启停检查后将其停用，不修改原有员工。
const assert = require('node:assert/strict');
const {randomUUID} = require('node:crypto');
const {chromium} = require('playwright-core');

const baseURL = process.env.OA_E2E_URL || '';
assert.match(baseURL, /^http:\/\/127\.0\.0\.1:\d+$/);
assert.notEqual(new URL(baseURL).port, '8090');
const errors = [];
const save = '.form-main button[type=submit]';
const confirm = '#confirmDialog button[value=confirm]';

async function session(browser, mobile = false) {
    const page = await browser.newPage({
        baseURL, viewport: mobile ? {width: 390, height: 844} : {width: 1440, height: 900}
    });
    page.setDefaultTimeout(8000);
    page.on('pageerror', e => errors.push(e.message));
    page.on('response', r => {
        if (r.status() >= 500) errors.push(r.status() + ' ' + r.url());
    });
    return page;
}

async function login(page, name, password, destination = '/dashboard') {
    await page.goto('/login');
    await page.fill('#username', name);
    await page.fill('#password', password);
    await page.click('.login-submit');
    await page.waitForURL(baseURL + destination);
}

async function pick(page, selector, label) {
    await page.locator(selector).evaluate((field, label) => {
        const option = [...field.options].find(o => o.text.includes(label));
        if (!option) throw new Error('缺少选项 ' + label);
        if (field.tomselect) field.tomselect.setValue(option.value);
        else {
            field.value = option.value;
            field.dispatchEvent(new Event('change', {bubbles: true}));
        }
    }, label);
}

async function saved(page, selector = save) {
    await page.click(selector);
    await page.locator('.flash-success').waitFor();
}

async function record(operator, name) {
    await operator.goto('/employees?keyword=' + name);
    const row = operator.locator('tbody tr').filter({has: operator.getByText('@' + name, {exact: true})});
    await row.waitFor();
    return row;
}

async function assignment(operator, name, department, role) {
    const row = await record(operator, name);
    await row.locator('a[href*="/edit"]').click();
    await operator.getByRole('link', {name: '任职与权限'}).click();
    await pick(operator, '#departmentId', department);
    await pick(operator, '#role', role);
    await saved(operator);
    assert.equal(await operator.inputValue('#keyword'), name);
}

async function disable(operator, name) {
    const row = await record(operator, name);
    await row.locator('a[data-action="停用账号"]').click();
    assert.equal(await operator.locator('input[name="revision"]').count(), 1);
    await operator.click(save);
    await saved(operator, confirm);
    assert.match(await operator.innerText('.flash-success'), /账号已停用/);
    assert.equal(await operator.inputValue('#keyword'), name);
}

async function checkLeadConflict(operator) {
    await pick(operator, '#delegateId', '周启航');
    assert.ok(await operator.isDisabled(save));
    assert.match(await operator.innerText('[data-lead-check]'), /不能为同一人/);
    await pick(operator, '#delegateId', '赵文博');
    assert.ok(await operator.isEnabled(save));
}

async function expired(page) {
    await page.goto('/dashboard');
    assert.equal(new URL(page.url()).pathname, '/login');
}

async function exercise(browser, actor, password) {
    const operator = await session(browser);
    const employee = await session(browser, true);
    const id = randomUUID().slice(0, 8);
    const name = 'check_' + actor + '_' + id;
    const team = '回归组' + id;
    const initial = randomUUID();
    const replacement = randomUUID();

    await login(operator, actor, password);
    await operator.goto('/departments/new');
    await operator.fill('#name', team);
    await operator.fill('#code', 'ORG_' + id);
    await pick(operator, '#parentId', '技术部');
    await pick(operator, '#managerId', '周启航');
    await checkLeadConflict(operator);
    await saved(operator);
    const unit = operator.locator('.org-unit').filter({hasText: team});
    await unit.locator('a[href$="/edit"]').click();
    await checkLeadConflict(operator);
    await pick(operator, '#parentId', '产品部');
    await operator.fill('#description', '组织调整回归');
    await saved(operator);
    assert.match(await unit.locator('.org-name a').getAttribute('title'), new RegExp('产品部 / ' + team));

    await operator.goto('/employees/new');
    const adminOption = operator.locator('#role option[value=ADMIN]');
    assert.equal(await adminOption.count(), actor === 'hr' ? 0 : 1);
    for (const [field, value] of Object.entries({
        username: name, fullName: '测试员工', email: name + '@example.test',
        position: '工程师', password: initial, confirmPassword: initial
    })) await operator.fill('#' + field, value);
    await pick(operator, '#departmentId', team);
    await saved(operator);
    await login(employee, name, initial);
    assert.equal((await employee.request.get('/employees')).status(), 403);
    assert.equal((await employee.request.get('/departments')).status(), 403);

    const filters = new URLSearchParams({keyword: name, role: 'EMPLOYEE', enabled: 'true'});
    await operator.goto('/employees?' + filters);
    await operator.locator('tbody .table-actions a[href*="/edit"]').first().click();
    await operator.click('.form-actions a');
    await operator.waitForURL(baseURL + '/employees?' + filters);
    await operator.locator('tbody .table-actions a[href*="/edit"]').first().click();
    await operator.fill('#fullName', '调整后员工');
    await operator.fill('#phone', '13888880000');
    await saved(operator);
    assert.equal(new URL(operator.url()).searchParams.toString(), filters.toString());
    await employee.goto('/profile');
    assert.equal(await employee.textContent('.account-label strong'), '调整后员工');
    assert.equal(await employee.innerText('.profile-name'), '调整后员工');
    assert.match(await employee.innerText('.profile-facts'), /13888880000/);
    assert.match(await employee.innerText('.profile-role'), new RegExp(team));
    await operator.goto('/departments');
    assert.ok(await unit.locator('.org-delete').isDisabled());

    // 调部门无需再次登录。角色变化、重置密码和停用必须使原会话失效。
    await assignment(operator, name, '财务部', '普通员工');
    await employee.reload();
    assert.match(await employee.innerText('.profile-role'), /普通员工 · 财务部/);
    await assignment(operator, name, '财务部', '财务专员');
    await expired(employee);
    await login(employee, name, initial);
    assert.equal((await employee.request.get('/payments')).status(), 200);
    assert.equal((await employee.request.get('/employees')).status(), 403);

    const reset = await record(operator, name);
    await reset.locator('form[data-action="重置密码"] button').click();
    await operator.click(confirm);
    const temp = await operator.innerText('main .section-note code');
    await operator.reload();
    assert.equal(await operator.locator('main .section-note code').count(), 0);
    await expired(employee);
    await login(employee, name, temp, '/profile');
    await employee.goto('/payments');
    assert.equal(new URL(employee.url()).pathname, '/profile');
    await employee.fill('#currentPassword', temp);
    await employee.fill('#newPassword', replacement);
    await employee.fill('#confirmPassword', replacement);
    await employee.click('.profile-form button[type=submit]');
    await employee.waitForURL(baseURL + '/login?changed');
    await login(employee, name, replacement);
    await disable(operator, name);
    await expired(employee);
    await login(employee, name, replacement, '/login?error');

    const enable = await record(operator, name);
    await enable.locator('form[data-action="启用账号"] button').click();
    await saved(operator, confirm);
    await login(employee, name, replacement);
    await disable(operator, name);
    await expired(employee);
    await operator.goto('/departments');
    await unit.locator('.org-delete').click();
    await saved(operator, confirm);
    assert.equal(await unit.count(), 0);

    const admin = await record(operator, 'admin');
    assert.equal(await admin.locator('a[href*="/edit"]').count(), actor === 'hr' ? 0 : 1);
    assert.equal((await operator.request.get('/audit')).status(), actor === 'hr' ? 403 : 200);
    await employee.context().close();
    await operator.context().close();
    console.log('PASS', actor, '部门增改删、入职建档、在职资料同步、调岗授权、强制改密、停用恢复及权限边界');
}

(async () => {
    const browser = await chromium.launch(process.env.CHROME_PATH
        ? {executablePath: process.env.CHROME_PATH} : {channel: 'chrome'});
    try {
        await exercise(browser, 'hr', 'hr123');
        await exercise(browser, 'admin', 'admin123');
        assert.deepEqual(errors, []);
    } finally {
        await browser.close();
    }
})().catch(e => { console.error(e, errors); process.exitCode = 1; });
