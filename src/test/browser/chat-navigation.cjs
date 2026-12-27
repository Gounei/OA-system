// 连接隔离演示实例，拦截全部聊天接口，不写入消息或已读记录。
// OA_E2E_URL=http://127.0.0.1:18971 node src/test/browser/chat-navigation.cjs
const assert = require('node:assert/strict');
const {chromium} = require('playwright-core');

const baseURL = process.env.OA_E2E_URL;
assert.match(baseURL || '', /^http:\/\/127\.0\.0\.1:\d+$/);
assert.notEqual(new URL(baseURL).port, '8090', '请指定隔离测试实例');

async function check(browser) {
    const page = await browser.newPage({baseURL, viewport: {width: 1440, height: 810}});
    page.setDefaultTimeout(6000);
    const errors = [], syncs = [], reads = [], sends = [], loads = [];
    page.on('pageerror', error => errors.push(error.message));
    await page.goto('/login');
    await page.fill('#username', 'admin');
    await page.fill('#password', 'admin123');
    await page.click('.login-submit');
    await page.waitForURL('**/dashboard');
    const actor = Number(await page.getAttribute('#sidebar', 'data-actor'));
    const peers = [{id: 0, enabled: true, name: '全员群', memberCount: 36}];
    for (let i = 2; i <= 35; i++) {
        peers.push({id: i, name: '测试同事' + i, department: '产品部', position: '经理', enabled: i !== 4});
    }
    const line = id => ({id: 100 + id, mine: false, senderName: '同事', senderId: 2, body: '会话内容 ' + id,
        time: '2026-01-01T10:30:00'});
    let release, hold = true, releaseSend;
    await page.route(/\/api\/chat(?:[/?]|$)/, async route => {
        const request = route.request();
        const url = new URL(request.url());
        // 模拟不支持事件流的代理，继续验证轮询模式和离开时清理。
        if (url.pathname.endsWith('/updates')) return route.fulfill({status: 204});
        if (url.pathname.endsWith('/read')) {
            reads.push(url.pathname);
            return route.fulfill({status: 204});
        }
        if (url.pathname.endsWith('/send')) {
            sends.push({path: url.pathname, data: new URLSearchParams(request.postData())});
            if (sends.length === 1) {
                await new Promise(resolve => { releaseSend = resolve; });
                return route.fulfill({status: 400, json: {error: '模拟网络异常'}});
            }
            return route.fulfill({json: {id: 501}});
        }
        if (url.pathname.endsWith('/context')) {
            return route.fulfill({json: {actor, lines: [line(2)], older: false, newer: false}});
        }
        const peer = url.searchParams.get('peer');
        syncs.push(peer);
        if (peer === '2' && hold) {
            hold = false;
            await new Promise(resolve => { release = resolve; });
        }
        const chats = peers.map(p => ({
            peer: p, unread: p.id === 2 ? 1 : 0, firstUnread: p.id === 2 ? 102 : null, preview: '预览'
        }));
        const lines = url.searchParams.has('after') ? [] : [line(Number(peer))];
        return route.fulfill({json: {actor, chats, readers: [], seenThrough: 0, readThrough: 0,
            batch: peer ? {actor, lines, more: false} : null, moreNew: false}});
    });
    page.on('request', r => { if (r.isNavigationRequest()) loads.push(r.url()); });
    await page.click('#sidebar a[href="/chat"]');
    await page.waitForSelector('#messages [data-message-id="100"]');
    const index = await page.locator('.chat-index').elementHandle();
    const person = id => '#recent [href="/chat/' + id + '"]';
    await page.fill('#chatBody', '群聊草稿');
    const first = await page.locator('#messages .bubble').elementHandle();
    await page.click(person('company'));
    assert.ok(await first.evaluate(el => el === document.querySelector('#messages .bubble')));
    await page.fill('#filterChat', '测试同事');
    const delayed = page.waitForRequest('**/api/chat?peer=2&resume=true');
    await page.click(person(2));
    await delayed;
    await page.waitForURL('**/chat/2');
    await page.fill('#chatBody', '同事2草稿');
    await page.click(person(3));
    await page.waitForSelector('#messages [data-message-id="103"]');
    release();
    await page.waitForTimeout(320);
    assert.equal(await page.innerText('#messages .bubble'), '会话内容 3');
    assert.equal(await page.inputValue('#chatBody'), '');
    assert.equal(await page.inputValue('#filterChat'), '测试同事');
    assert.equal(await page.innerText('#peerInfo'), '产品部 · 经理');
    assert.deepEqual(reads, [], '切换前的延迟响应不得越过新会话提交回执');
    await page.goBack();
    await page.waitForSelector('#messages [data-message-id="102"]');
    assert.equal(await page.inputValue('#chatBody'), '同事2草稿');
    await page.goForward();
    await page.waitForSelector('#messages [data-message-id="103"]');
    await page.click(person(4));
    await page.waitForSelector('#peerDisabled');
    assert.equal(await page.isVisible('#compose'), false);
    await page.locator(person(22)).scrollIntoViewIfNeeded();
    const top = await page.locator('#recent').evaluate(el => el.scrollTop);
    assert.ok(top > 0);
    await page.click(person(22));
    await page.waitForSelector('#messages [data-message-id="122"]');
    assert.equal(await page.locator('#recent').evaluate(el => el.scrollTop), top);
    await page.fill('#filterChat', '');
    await page.click(person('company'));
    assert.equal(await page.inputValue('#chatBody'), '群聊草稿');
    assert.ok(await index.evaluate(el => el === document.querySelector('.chat-index')));

    // 发送中的消息在原会话处理失败和重试，不串到新收件人。
    const sent = page.waitForRequest('**/api/chat/0/send');
    await page.click('#compose button');
    await sent;
    await page.click(person(3));
    releaseSend();
    await page.waitForSelector('#messages [data-message-id="103"]');
    assert.equal(await page.isVisible('#outbox'), false);
    await page.click(person('company'));
    await page.getByRole('button', {name: '重试', exact: true}).click();
    await page.waitForSelector('#outbox', {state: 'hidden'});
    assert.deepEqual(sends.map(entry => entry.path), ['/api/chat/0/send', '/api/chat/0/send']);
    assert.equal(sends[0].data.get('clientId'), sends[1].data.get('clientId'));
    assert.equal(sends[1].data.get('body'), '群聊草稿');

    const fallback = syncs.length;
    await page.waitForTimeout(2900);
    assert.ok(syncs.length > fallback, '事件流不可用时仍应补拉');
    await page.click('#sidebar a[href="/dashboard"]');
    await page.waitForSelector('.welcome');
    const count = syncs.length;
    await page.waitForTimeout(2700);
    assert.equal(syncs.length, count, '离开消息后应停止轮询');
    await page.setViewportSize({width: 390, height: 844});
    await page.click('.mobile-dock a[href="/chat"]');
    await page.waitForSelector(person(2));
    assert.equal(syncs.at(-1), null, '手机会话列表不预读消息');
    await page.click(person(2));
    await page.waitForSelector('#messages [data-message-id="102"]');
    assert.equal(await page.isVisible('.mobile-dock'), false);
    await page.fill('#chatBody', '手机未发');
    await page.click('.return-chats');
    await page.waitForSelector('.mobile-dock a[href="/chat"]');
    await page.goForward();
    await page.waitForSelector('#chatBody');
    assert.equal(await page.inputValue('#chatBody'), '手机未发');
    await page.goBack();
    await page.waitForSelector(person(2));
    assert.deepEqual(loads, [], '会话切换和模块间跳转均不得整页导航');

    await page.goto('/chat/2?messageId=102');
    await page.waitForSelector('#contextLines .is-located');
    assert.equal(await page.isVisible('.mobile-dock'), false);
    await page.click('.return-chats');
    await page.waitForSelector('.mobile-dock a[href="/chat"]');
    assert.equal(new URL(page.url()).pathname, '/chat');
    assert.equal(loads.length, 1, '深链返回列表不得额外刷新');
    assert.deepEqual(errors, []);
    console.log('PASS 会话局部切换、草稿和重试隔离、延迟响应、历史、移动导航、离开后停止轮询');
}
(async () => {
    const browser = await chromium.launch(process.env.CHROME_PATH
        ? {executablePath: process.env.CHROME_PATH} : {channel: 'chrome'});
    try { await check(browser); }
    finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });
