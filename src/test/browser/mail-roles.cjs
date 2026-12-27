// 仅在隔离的本机演示邮箱中运行。每类角色均收发测试邮件，并检查草稿、抄送、附件和已读状态。
// OA_E2E_URL=http://127.0.0.1:18971 node src/test/browser/mail-roles.cjs
const assert = require('node:assert/strict');
const { randomUUID } = require('node:crypto');
const { chromium } = require('playwright-core');
const baseURL = process.env.OA_E2E_URL;
assert.match(baseURL || '', /^http:\/\/127\.0\.0\.1:\d+$/);
assert.notEqual(new URL(baseURL).port, '8090', '请指定隔离测试实例');
const roles = [
    ['admin', 'admin123', '陈明远'], ['hr', 'hr123', '林晓雯'], ['manager', 'manager123', '周启航'],
    ['finance', 'finance123', '沈静怡'], ['zhangwei', '123456', '张伟']
].map(([username, password, name]) => ({
    username, password, name, email: (username === 'admin' ? 'oa-admin' : username) + '@flowoa.test'
}));
const token = randomUUID().slice(0, 8);
let stage = '登录', errors = 0;

async function login(browser, actor) {
    const page = actor.page = await browser.newPage({baseURL, viewport: {width: 1440, height: 900}});
    page.setDefaultTimeout(10000);
    page.on('pageerror', () => errors++);
    await page.goto('/login');
    assert.equal(new URL(page.url()).origin, baseURL);
    await page.fill('#username', actor.username);
    await page.fill('#password', actor.password);
    await page.click('.login-submit');
    await page.waitForURL(baseURL + '/dashboard');
    const response = await page.request.get('/api/mail/session', {maxRedirects: 0});
    assert.equal(response.status(), 200);
    const session = await response.json();
    assert.equal(session.mode, 'local');
    assert.equal(session.self.email, actor.email);
    assert.equal(session.contacts, undefined);
}

async function message(page, folder, predicate) {
    const deadline = Date.now() + 25000;
    do {
        const response = await page.request.get('/api/mail/messages?folder=' + folder, {maxRedirects: 0});
        assert.equal(response.status(), 200);
        const data = await response.json();
        const hit = data.messages.find(predicate);
        if (hit) return hit;
        await page.waitForTimeout(300);
    } while (Date.now() < deadline);
    throw new Error('等待邮件超时');
}

async function sentBy(actor, to, cc) {
    const page = actor.page;
    const subject = '沟通回归 ' + token + ' ' + actor.username;
    stage = actor.username + ' 从通讯录进入邮箱';
    await page.goto('/contacts?keyword=' + encodeURIComponent(to.name));
    const entry = page.locator('a[href^="/mail?composeTo="]');
    await entry.click();
    await page.locator('.mail-tag').filter({hasText: to.name}).waitFor();
    assert.equal(new URL(page.url()).search, '');
    await page.click('#mailShowCc');
    await page.fill('#mailCc', cc.name);
    await page.locator('#mailSuggestions [role=option]').filter({hasText: cc.email}).waitFor();
    await page.press('#mailCc', 'Enter');
    await page.locator('[data-kind=cc] .mail-tag').filter({hasText: cc.name}).waitFor();
    stage = actor.username + ' 自动保存、替换草稿';
    await page.fill('#mailSubject', subject);
    await page.fill('#mailBody', '第一次保存');
    await page.locator('#mailSaveState').filter({hasText: '已保存'}).waitFor();
    const draft = await message(page, 'drafts', m => m.subject === subject);
    await page.click('#mailMinimize');
    await page.click('[data-folder=drafts]');
    await page.locator('.mail-row[data-id="' + draft.id + '"]').click();
    await page.fill('#mailBody', '参会时间已更新 ' + token);
    await page.setInputFiles('#mailFiles', {name: '议程.txt', mimeType: 'text/plain', buffer: Buffer.from(token)});
    await page.locator('#mailSaveState').filter({hasText: '已保存'}).waitFor();
    const replace = await message(page, 'drafts', m => m.subject === subject && m.hasAttachment);
    assert.notEqual(replace.id, draft.id);
    assert.equal(await page.locator('.mail-row').filter({hasText: subject}).count(), 1);
    assert.equal(await page.locator('.mail-row').filter({hasText: subject}).getAttribute('data-id'), replace.id);
    stage = actor.username + ' 发送后核验已发送、收件人与抄送人';
    await page.click('#mailSend');
    await page.waitForSelector('#mailComposer', {state: 'hidden'});
    assert.equal(await page.locator('.mail-row').filter({hasText: subject}).count(), 0);
    const sent = await message(page, 'sent', m => m.subject === subject);
    assert.equal(sent.to[0].email, to.email);
    assert.equal(sent.cc[0].email, cc.email);
    const incoming = await message(to.page, 'inbox', m => m.subject === subject);
    const copy = await message(cc.page, 'inbox', m => m.subject === subject);
    assert.equal(copy.from[0].email, actor.email);
    assert.equal(incoming.seen, false);
    stage = to.username + ' 搜索、阅读、标记未读和标记已读';
    await to.page.goto('/mail');
    const filter = to.page.waitForResponse(response => {
        const url = new URL(response.url());
        return url.pathname === '/api/mail/messages' && url.searchParams.get('q') === subject;
    });
    await to.page.fill('#mailSearch', subject);
    await filter;
    await to.page.locator('.mail-row').filter({hasText: subject}).click();
    await to.page.locator('#mailContent').filter({hasText: token}).waitFor();
    await to.page.locator('#mailDownloads').filter({hasText: '议程.txt'}).waitFor();
    await to.page.locator('#mailMark').filter({hasText: '标为未读'}).click();
    await message(to.page, 'inbox', m => m.id === incoming.id && !m.seen);
    await to.page.locator('#mailMark').filter({hasText: '标为已读'}).click();
    await message(to.page, 'inbox', m => m.id === incoming.id && m.seen);
    console.log('PASS', actor.username, '→', to.username, '抄送', cc.username);
    return subject;
}

async function replyForward(reader, sender, cc, target) {
    stage = '回复全部';
    const page = reader.page;
    await page.click('#mailReplyAll');
    assert.equal(await page.locator('.mail-tag').count(), 2);
    await page.fill('#mailBody', '确认会议时间 ' + token);
    const subject = await page.inputValue('#mailSubject');
    await page.click('#mailSend');
    await page.waitForSelector('#mailComposer', {state: 'hidden'});
    for (const person of [sender, cc]) await message(person.page, 'inbox', m => m.subject === subject);
    stage = '带附件转发与手动输入邮箱';
    await page.click('#mailForward');
    await page.locator('#mailUploads').filter({hasText: '议程.txt'}).waitFor();
    await page.fill('#mailTo', target.email);
    const forward = await page.inputValue('#mailSubject');
    await page.click('#mailSend');
    await page.waitForSelector('#mailComposer', {state: 'hidden'});
    await message(target.page, 'inbox', m => m.subject === forward && m.hasAttachment);
    console.log('PASS 回复全部、带附件转发、手动输入邮箱');
}

(async () => {
    const browser = await chromium.launch(process.env.CHROME_PATH
        ? {executablePath: process.env.CHROME_PATH} : {channel: 'chrome'});
    try {
        await Promise.all(roles.map(role => login(browser, role)));
        for (const [i, actor] of roles.entries()) {
            await sentBy(actor, roles[(i + 1) % roles.length], roles[(i + 2) % roles.length]);
        }
        await replyForward(roles[0], roles[4], roles[1], roles[2]);
        assert.equal(errors, 0);
    } finally { await browser.close(); }
})().catch(e => {
    console.error('FAIL ' + stage + '（' + e.name + '，编号 ' + token + '）');
    process.exitCode = 1;
});
