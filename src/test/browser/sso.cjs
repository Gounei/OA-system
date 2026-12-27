// 启动本地 OA 后运行 node src/test/browser/sso.cjs。默认使用 8090 的预置账号验证登录。
// 仅全新内存演示库可选 SSO_TEST_DISABLE=1，临时停用张伟并在 finally 中恢复。
const assert = require('node:assert/strict');
const { chromium } = require('playwright-core');

function localOrigin(name, fallback, host = '127.0.0.1') {
    const port = Number(process.env[name] || fallback);
    assert.ok(Number.isInteger(port) && port > 0 && port <= 65535, name);
    return 'http://' + host + ':' + port;
}

const oa = localOrigin('SSO_OA_PORT', 8090);
const idp = localOrigin('SSO_IDP_PORT', 18080);
const portal = localOrigin('SSO_PORTAL_PORT', 18092, 'localhost');
const login = 'a.sso-login[href$="/oauth2/authorization/keycloak"]';
const logout = 'form[action="/logout"] button[type="submit"]';

async function expectIdentityLogin(page) {
    const url = new URL(page.url());
    assert.equal(url.origin, idp, '应进入本机认证中心');
    assert.ok(url.pathname.startsWith('/realms/flowoa/'));
    await page.locator('input[name="username"]').waitFor();
    await page.locator('input[name="password"]').waitFor();
}

async function enterCredentials(page, username, password) {
    await expectIdentityLogin(page);
    await page.fill('input[name="username"]', username);
    await page.fill('input[name="password"]', password);
    await page.locator('form:has(input[name="password"]) [type="submit"]').click();
}

async function signIn(page, username, password) {
    await page.goto(oa + '/login');
    await page.click(login);
    await enterCredentials(page, username, password);
}

async function signInLocal(page, username, password) {
    const response = await page.goto(oa + '/login');
    assert.ok(await page.isVisible(login));
    await page.fill('#username', username);
    await page.fill('#password', password);
    await page.click('.login-submit');
    await page.waitForURL(oa + '/dashboard');
    return response;
}

async function openPortal(page) {
    const [other] = await Promise.all([
        page.context().waitForEvent('page'),
        page.click('a[data-sso-portal]')
    ]);
    await other.waitForURL(url => url.origin === portal);
    return other;
}

async function checkLocal(context) {
    const page = await context.newPage();
    await signInLocal(page, 'zhangwei', '123456');
    assert.equal(await page.innerText('.account-label strong'), '张伟');
    const profile = await context.request.get(oa + '/api/sso/me', { maxRedirects: 0 });
    assert.equal(profile.status(), 401, '已登录的 OA 会话不能代替门户访问令牌');
    assert.ok(await page.isHidden('a[data-sso-portal]'));
    const other = await context.newPage();
    await other.goto(portal + '/');
    await expectIdentityLogin(other);
    await page.click(logout);
    await page.waitForURL(oa + '/login?logout');
    console.log('PASS 本地密码登录仍可用，且不会自动登录独立门户');
    // 只有三名预置员工绑定了统一身份。各角色单独验证本地登录与门户令牌的边界。
    for (const [user, password, name] of [['manager', 'manager123', '周启航'], ['admin', 'admin123', '陈明远'],
        ['finance', 'finance123', '沈静怡'], ['hr', 'hr123', '林晓雯']]) {
        await signInLocal(page, user, password);
        assert.equal(await page.innerText('.account-label strong'), name);
        assert.equal((await context.request.get(oa + '/api/sso/me', {maxRedirects: 0})).status(), 401);
        assert.ok(await page.isHidden('a[data-sso-portal]'));
        await page.click(logout);
        await page.waitForURL(oa + '/login?logout');
    }
    console.log('PASS 五种角色的本地会话都无法代替独立门户令牌');
}

async function checkEmployee(context) {
    const pkce = new Map();
    context.on('request', request => {
        const url = new URL(request.url());
        if (url.origin === idp && url.pathname.endsWith('/protocol/openid-connect/auth')) {
            const client = url.searchParams.get('client_id');
            pkce.set(client, url.searchParams.get('code_challenge') && url.searchParams.get('code_challenge_method'));
        }
    });
    const page = await context.newPage();
    // 从 localhost 打开登录页，授权请求与回调都应在 OA 的 127.0.0.1 域下建立会话。
    await page.goto(localOrigin('SSO_OA_PORT', 8090, 'localhost') + '/login');
    assert.ok(await page.isVisible('.sso-login'), '当前实例未启用 SSO');
    assert.ok(await page.isEnabled('.login-submit'), '本地密码登录不应受统一认证启动影响');
    await page.fill('#username', 'zhangwei');
    await page.fill('#password', '123456');
    await page.waitForFunction(() => !document.querySelector('.sso-login[aria-disabled="true"]'),
        null, { timeout: 240000 });
    assert.ok(await page.isVisible(login), '统一认证启动失败，检查本机服务日志');
    assert.equal(await page.inputValue('#username'), 'zhangwei');
    assert.equal(await page.inputValue('#password'), '123456');
    assert.equal(await page.locator(login).evaluate(link => link.href), oa + '/oauth2/authorization/keycloak');
    await page.click(login);
    await enterCredentials(page, 'zhangwei', '123456');
    await page.waitForURL(oa + '/dashboard');
    assert.equal(await page.innerText('.account-label strong'), '张伟');
    await page.goto(oa + '/profile');
    assert.equal(await page.innerText('.profile-form h2'), '修改 OA 密码');
    assert.equal(await page.getAttribute('#currentPassword', 'placeholder'), '请输入原密码');
    assert.doesNotMatch(await page.innerText('.profile-form'), /演示账号|本地密码|所有设备需重新登录/);
    const forbidden = await page.goto(oa + '/manage');
    assert.equal(forbidden.status(), 403, '普通员工不能访问管理后台');
    await page.goto(oa + '/dashboard');

    const other = await openPortal(page);
    assert.match(await other.innerText('body'), /张伟|zhangwei/);
    assert.deepEqual(pkce, new Map([['flow-oa', 'S256'], ['flow-portal', 'S256']]),
        'OA 和门户须分别发起独立的 PKCE 授权请求');
    const [download] = await Promise.all([
        other.waitForEvent('download'),
        other.click('a[href="/card.vcf"]')
    ]);
    assert.match(download.suggestedFilename(), /\.vcf$/);
    const chunks = [];
    for await (const chunk of await download.createReadStream()) chunks.push(chunk);
    const card = Buffer.concat(chunks).toString('utf8');
    assert.match(card, /BEGIN:VCARD/);
    assert.match(card, /FN:张伟/);
    assert.match(card, /zhangwei@flowoa\.local/);
    await page.reload();
    assert.equal(await page.innerText('.account-label strong'), '张伟');
    console.log('PASS 两个独立客户端只需一次认证，员工权限和电子名片内容正确');

    const independent = await context.browser().newPage();
    try {
        await independent.goto(portal + '/');
        await expectIdentityLogin(independent);
    } finally {
        await independent.close();
    }
    console.log('PASS 未共享 Cookie 的独立浏览器仍需认证');

    await page.click(logout);
    await page.waitForURL(oa + '/login?logout');
    await page.goto(oa + '/dashboard');
    assert.equal(new URL(page.url()).pathname, '/login');
    // 保留另一个应用的原会话 Cookie，验证服务端协同登出。
    await other.goto(portal + '/');
    await expectIdentityLogin(other);
    console.log('PASS 从 OA 退出后，原门户会话也不能继续访问');
}

async function checkManager(context) {
    const page = await context.newPage();
    await signIn(page, 'manager', 'manager123');
    await page.waitForURL(oa + '/dashboard');
    assert.equal(await page.innerText('.account-label strong'), '周启航');
    const other = await openPortal(page);
    assert.match(await other.innerText('body'), /周启航/);
    assert.equal((await page.goto(oa + '/approvals')).status(), 200);
    assert.equal((await page.goto(oa + '/manage')).status(), 403);
    console.log('PASS 经理统一登录后可进入审批队列、在门户查看本人名片，无法进入管理后台');
}

async function checkAdmin(context) {
    const page = await context.newPage();
    await signIn(page, 'admin', 'admin123');
    await page.waitForURL(oa + '/dashboard');
    assert.equal(await page.innerText('.account-label strong'), '陈明远');
    const result = await page.goto(oa + '/manage');
    assert.ok(result.ok());
    await page.locator('.org-overview').waitFor();
    await page.goto(oa + '/audit');
    assert.match(await page.innerText('main'), /通过统一身份认证登录/);
    await page.goto(oa + '/dashboard');
    const other = await openPortal(page);
    await other.click('form[action="/logout"] button');
    await other.waitForURL(oa + '/login?logout');
    await page.goto(oa + '/dashboard');
    assert.equal(new URL(page.url()).pathname, '/login');
    console.log('PASS 管理员可访问管理后台，从门户退出后 OA 也要求重新登录');
}

async function checkUnbound(context) {
    const page = await context.newPage();
    await signIn(page, 'visitor', 'visitor123');
    await page.waitForURL(oa + '/login?ssoError');
    await page.locator('[role="alert"]').waitFor();
    const other = await context.newPage();
    await other.goto(oa + '/dashboard');
    assert.equal(new URL(other.url()).pathname, '/login');
    assert.ok(await page.isVisible('.login-submit'));
    const denied = await other.goto(portal + '/');
    assert.equal(denied.status(), 403, '未绑定员工也不能进入独立门户');
    assert.match(await other.innerText('body'), /无法访问员工服务门户/);
    assert.ok(await other.isHidden('a[href="/card.vcf"]'));
    await page.click('a.sso-login[href$="/oauth2/authorization/keycloak?switch=true"]');
    // Keycloak 会先显示上次使用的账号，点击更换账号后可以输入其他用户名。
    if (await page.locator('#reset-login').isVisible()) await page.click('#reset-login');
    await enterCredentials(page, 'zhangwei', '123456');
    await page.waitForURL(oa + '/dashboard');
    assert.equal(await page.innerText('.account-label strong'), '张伟');
    await page.click(logout);
    await page.waitForURL(oa + '/login?logout');
    console.log('PASS 两个应用都拒绝未绑定账号，允许从错误页切换到已绑定员工');
}

async function checkDisable(context) {
    const page = await context.newPage();
    await signIn(page, 'zhangwei', '123456');
    await page.waitForURL(oa + '/dashboard');
    const other = await openPortal(page);
    await other.locator('a[href="/card.vcf"]').waitFor();
    const admin = await context.browser().newPage();
    try {
        const response = await signInLocal(admin, 'admin', 'admin123');
        assert.equal(response.headers()['x-flowoa-sso-demo'], 'memory', '仅允许停用临时内存演示库账号');
        const records = oa + '/employees?keyword=zhangwei';
        const row = admin.locator('tbody tr').filter({hasText: '@zhangwei'});
        const disable = row.locator('a[data-action="停用账号"]');
        const enable = row.locator('form[data-action="启用账号"] button');
        const confirm = '#confirmDialog button[value=confirm]';
        await admin.goto(records);
        assert.match(await row.innerText(), /EMP0009/);
        await disable.click();
        const handover = await admin.innerText('[data-handover]');
        assert.match(handover, /没有需要转交的会议或共享日程/);
        assert.doesNotMatch(handover, /撤回|退回/, '请使用没有待交接事项的全新演示库');
        await admin.click('.form-main button[type=submit]');
        try {
            await admin.click(confirm);
            await admin.locator('.flash-success').filter({hasText: '账号已停用'}).waitFor();
            await page.goto(oa + '/dashboard');
            assert.equal(new URL(page.url()).pathname, '/login');
            assert.equal((await other.goto(portal + '/')).status(), 403);
            const blocked = await context.request.get(portal + '/card.vcf', {maxRedirects: 0});
            assert.equal(blocked.status(), 403);
            assert.doesNotMatch(await blocked.text(), /BEGIN:VCARD/);
        } finally {
            await admin.goto(records);
            if (await enable.isVisible()) {
                await enable.click();
                await admin.click(confirm);
                await admin.locator('.flash-success').filter({hasText: '账号已启用'}).waitFor();
            }
            await admin.goto(records);
            await disable.waitFor();
        }
    } finally {
        await admin.close();
    }
    console.log('PASS 停用员工后 OA 和门户均拒绝旧会话，无法下载名片，已恢复测试账号');
}

(async () => {
    const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || undefined,
        channel: process.env.CHROME_PATH ? undefined : 'chrome', headless: true });
    try {
        const tests = [checkEmployee, checkLocal, checkManager, checkAdmin, checkUnbound];
        if (process.env.SSO_TEST_DISABLE === '1') tests.push(checkDisable);
        for (const test of tests) {
            const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
            context.setDefaultTimeout(15000);
            try { await test(context); } finally { await context.close(); }
        }
    } finally {
        await browser.close();
    }
})().catch(error => { console.error(error); process.exitCode = 1; });
