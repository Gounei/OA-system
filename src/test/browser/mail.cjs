// 本机 OA 和邮件服务就绪后运行 node src/test/browser/mail.cjs，会在两个演示邮箱间发送一封邮件及回复。
// 可用 MAIL_OA_PORT 指定本机 OA 端口。需要 playwright-core 和 Chrome。
const assert = require('node:assert/strict');
const { randomUUID } = require('node:crypto');
const { chromium } = require('playwright-core');

const port = Number(process.env.MAIL_OA_PORT || 8090);
assert.ok(Number.isInteger(port) && port >= 1 && port <= 65535, '请检查 MAIL_OA_PORT');
const baseURL = 'http://127.0.0.1:' + port;
const token = randomUUID().slice(0, 8);
const subject = '项目复盘会议纪要 · ' + token;
const body = '王芳，你好！\n请核对附件里的会议纪要，如有遗漏请回复补充。';
const reply = '纪要已核对，行动项和负责人都已确认。';
const file = { name: '会议纪要.txt', mimeType: 'text/plain', buffer: Buffer.from('项目复盘会议纪要 ' + token) };
let stage = '启动浏览器';
let pageErrors = 0;

async function openMailbox(browser, username) {
    const page = await browser.newPage({ baseURL, viewport: { width: 1440, height: 900 } });
    page.setDefaultTimeout(15000);
    page.on('pageerror', () => pageErrors++);
    await page.goto('/login');
    assert.equal(new URL(page.url()).origin, baseURL);
    await page.fill('#username', username);
    await page.fill('#password', '123456');
    await page.click('.login-submit');
    await page.waitForURL(baseURL + '/dashboard');
    await page.locator('.workspace-nav a[href="/mail"]').click();
    await page.waitForURL(url => url.origin === baseURL && url.pathname === '/mail');
    await ready(page, username);
    return page;
}

async function ready(page, username) {
    await page.locator('#mailApp[data-mode="local"][data-address="' + username + '@flowoa.test"]').waitFor();
}

// 等待真实邮箱完成投递、草稿替换或已读状态同步。每轮只检查本次操作的邮件。
async function waitList(page, folder, condition) {
    const deadline = Date.now() + 30000;
    while (Date.now() < deadline) {
        const response = await page.request.get('/api/mail/messages?folder=' + folder, { maxRedirects: 0 });
        assert.equal(response.status(), 200);
        const { messages } = await response.json();
        const result = condition(messages);
        if (result) return result;
        await new Promise(resolve => setTimeout(resolve, 750));
    }
    throw new Error('等待邮箱同步超时');
}

function row(page, message) {
    return page.locator('.mail-row[data-id=' + JSON.stringify(message.id) + ']').filter({ hasText: token });
}

async function checkWidth(page) {
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
        '页面不应横向溢出');
}

async function checkDownload(page) {
    const link = page.locator('#mailReader a.mail-attachment').filter({ hasText: file.name });
    const [download] = await Promise.all([page.waitForEvent('download'), link.click()]);
    assert.equal(download.suggestedFilename(), file.name);
    const chunks = [];
    for await (const chunk of await download.createReadStream()) chunks.push(chunk);
    assert.ok(Buffer.concat(chunks).equals(file.buffer), '下载附件应与原始文件一致');
}

async function compose(page) {
    stage = '通讯录搜索和选择收件人';
    await page.click('#mailCompose');
    await page.click('#mailPickTo');
    await page.fill('#mailContactQuery', '王芳');
    const option = page.locator('#mailPicker label.contact-option').filter({ hasText: 'wangfang@flowoa.test' });
    await option.click();
    assert.ok(await option.locator('input[type=checkbox]').isChecked());
    await page.click('#mailPickDone');
    await page.locator('#mailPicker').waitFor({ state: 'hidden' });

    stage = '自动保存含附件的草稿';
    await page.fill('#mailSubject', subject);
    await page.fill('#mailBody', body);
    await page.setInputFiles('#mailFiles', file);
    await page.locator('#mailSaveState').filter({ hasText: '已保存' }).waitFor();
    await waitList(page, 'drafts', list => list.find(m => m.subject === subject && m.hasAttachment));
    await page.click('#mailClose');
    await page.locator('#mailComposer').waitFor({ state: 'hidden' });
    await page.reload();
    await ready(page, 'zhangwei');

    stage = '重新打开草稿并检查收件人、正文与附件';
    await page.click('[data-folder="drafts"]');
    const draft = await waitList(page, 'drafts', list => list.find(m => m.subject === subject));
    assert.deepEqual(draft.to.map(person => person.email), ['wangfang@flowoa.test']);
    await row(page, draft).click();
    await page.locator('#mailComposer').filter({ hasText: file.name }).waitFor();
    assert.equal(await page.inputValue('#mailSubject'), subject);
    assert.equal((await page.inputValue('#mailBody')).trim(), body);
    console.log('PASS 通讯录选人、附件上传、自动存稿与刷新后续写');

    stage = '发送草稿并核对已发送列表';
    await page.click('#mailSend');
    await page.locator('#mailComposer').waitFor({ state: 'hidden' });
    await page.click('[data-folder="sent"]');
    const sent = await waitList(page, 'sent', list => list.find(m => m.subject === subject));
    await row(page, sent).click();
    await page.locator('#mailReader').filter({ hasText: body }).waitFor();
    await waitList(page, 'drafts', list => !list.some(m => m.subject === subject));
    console.log('PASS 发送后移出草稿箱，已发送可查看原文');
}

async function receiveAndReply(recipient, sender) {
    stage = '手机收件、阅读与下载附件';
    await recipient.setViewportSize({ width: 390, height: 844 });
    const incoming = await waitList(recipient, 'inbox', list => list.find(m => m.subject === subject));
    await recipient.click('#mailRefresh');
    await checkWidth(recipient);
    await row(recipient, incoming).click();
    await recipient.locator('#mailReader').filter({ hasText: body }).waitFor();
    await checkWidth(recipient);
    await checkDownload(recipient);
    await waitList(recipient, 'inbox', list => list.find(m => m.id === incoming.id && m.seen));
    await recipient.click('#mailBack');
    await row(recipient, incoming).click();

    stage = '手机回复与原发件人收取回信';
    await recipient.click('#mailReply');
    await recipient.fill('#mailBody', reply);
    assert.ok((await recipient.inputValue('#mailSubject')).includes(token));
    await checkWidth(recipient);
    await recipient.click('#mailSend');
    await recipient.locator('#mailComposer').waitFor({ state: 'hidden' });
    const answer = await waitList(sender, 'inbox', list => list.find(m => m.subject.includes(token)));
    await sender.click('[data-folder="inbox"]');
    await row(sender, answer).click();
    await sender.locator('#mailReader').filter({ hasText: reply }).waitFor();
    console.log('PASS 手机端读信、已读同步、附件字节、返回列表及跨账号回复');
}

async function discard(page) {
    stage = '丢弃本轮新建的草稿';
    const title = '待核对会议议程 · ' + token;
    await page.click('#mailCompose');
    await page.fill('#mailSubject', title);
    await page.fill('#mailBody', '会议议程待补充。');
    await waitList(page, 'drafts', list => list.find(m => m.subject === title));
    assert.equal(await page.inputValue('#mailSubject'), title);
    await page.click('#mailDiscard');
    await page.click('#mailConfirmOk');
    await page.locator('#mailComposer').waitFor({ state: 'hidden' });
    await waitList(page, 'drafts', list => !list.some(m => m.subject === title));
    console.log('PASS 仅丢弃本次新建的草稿');
}

(async () => {
    const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || undefined,
        channel: process.env.CHROME_PATH ? undefined : 'chrome', headless: true });
    try {
        stage = '登录两个本机演示邮箱';
        const [sender, recipient] = await Promise.all([
            openMailbox(browser, 'zhangwei'), openMailbox(browser, 'wangfang')
        ]);
        await compose(sender);
        await receiveAndReply(recipient, sender);
        await discard(sender);
        stage = '检查未处理的页面异常';
        assert.equal(pageErrors, 0);
    } finally {
        await browser.close();
    }
})().catch(error => {
    // 不回显浏览器调用参数、凭据或用户邮件。
    console.error('FAIL ' + stage + '（' + error.name + '，编号 ' + token + '）');
    process.exitCode = 1;
});
