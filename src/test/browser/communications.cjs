// 仅用于隔离演示库。创建会话、报销与会议室预约，邮件接口使用浏览器模拟数据，绝不投递。
// OA_E2E_URL=http://127.0.0.1:18971 node src/test/browser/communications.cjs
const assert = require('node:assert/strict');
const { chromium } = require('playwright-core');
const { randomUUID } = require('node:crypto');

const baseURL = process.env.OA_E2E_URL;
assert.match(baseURL || '', /^http:\/\/127\.0\.0\.1:\d+$/);
assert.notEqual(new URL(baseURL).port, '8090', '请指定隔离测试实例');
const errors = [];
const mobile = {width: 390, height: 844};

async function login(browser, username, password) {
    const page = await browser.newPage({baseURL, viewport: {width: 1440, height: 900}});
    page.setDefaultTimeout(8000);
    page.on('pageerror', e => errors.push(e.message));
    await page.goto('/login');
    assert.equal(new URL(page.url()).origin, baseURL);
    await page.fill('#username', username);
    await page.fill('#password', password);
    await page.click('.login-submit');
    await page.waitForURL(baseURL + '/dashboard');
    return page;
}

async function chatWatermark(browser) {
    const admin = await login(browser, 'admin', 'admin123');
    const group = await login(browser, 'zhangwei', '123456');
    const peer = await login(browser, 'manager', 'manager123');
    await admin.goto('/admin/security');
    const toggle = admin.locator('.watermark-setting [role=switch]');
    assert.equal(await toggle.getAttribute('aria-checked'), 'true');
    const stream = group.waitForResponse(r => r.url().endsWith('/api/chat/updates'));
    const updates = [];
    group.on('request', r => { if (new URL(r.url()).pathname === '/api/chat') updates.push(r.url()); });
    await group.goto('/chat/company');
    assert.match((await stream).headers()['content-type'], /text\/event-stream/);
    await group.waitForSelector('#recent .chat-person');
    await group.waitForTimeout(600);
    const initial = updates.length;
    await group.waitForTimeout(2900);
    assert.equal(updates.length, initial, '事件流连接后，空闲时不应反复同步');
    await peer.setViewportSize(mobile);
    await peer.goto('/chat/' + await group.getAttribute('#chat', 'data-actor'));
    await peer.fill('#chatBody', '保留这条未发送的消息');
    for (const enabled of [true, false, true]) {
        if (await toggle.getAttribute('aria-checked') !== String(enabled)) {
            await toggle.click();
            await admin.waitForSelector('.watermark-setting [aria-checked="' + enabled + '"]');
        }
        for (const [page, name] of [[group, '张伟'], [peer, '周启航']]) {
            const mark = page.locator('#chat .chat-watermark');
            await mark.waitFor({state: enabled ? 'visible' : 'hidden'});
            const text = await mark.locator('text').textContent();
            if (enabled) {
                assert.ok(text.startsWith(name + ' · EMP'));
                assert.equal(await mark.evaluate(el => getComputedStyle(el).pointerEvents), 'none');
            } else assert.equal(text, '');
        }
        assert.equal(await peer.inputValue('#chatBody'), '保留这条未发送的消息');
    }
    // 模拟同一浏览器其他标签页退出，原消息页应关闭订阅并离开旧会话。
    const logout = await peer.request.post('/logout', {
        form: {_csrf: await peer.getAttribute('#chat', 'data-token')}
    });
    assert.ok(logout.ok());
    await peer.waitForURL(url => url.pathname === '/login');
    await Promise.all([admin.close(), group.close(), peer.close()]);
    console.log('PASS 全员群和手机单聊默认显示查看人水印，开关同步不影响输入');
}

async function chat(browser) {
    const sender = await login(browser, 'manager', 'manager123');
    await sender.goto('/chat/company');
    const _csrf = await sender.getAttribute('#chat', 'data-token');
    await sender.goto('/dashboard');
    const ids = [];
    for (let i = 1; i <= 125; i++) {
        const response = await sender.request.post('/api/chat/0/send', {
            form: {_csrf, clientId: randomUUID(), body: '分页回归 ' + i}
        });
        assert.equal(response.status(), 200);
        ids.push((await response.json()).id);
    }
    const page = await login(browser, 'lina', '123456');
    await page.setViewportSize(mobile);
    const pages = [], reads = [];
    page.on('request', request => {
        const url = new URL(request.url());
        if (url.pathname === '/api/chat' && url.searchParams.has('peer')) pages.push(url.search);
        if (url.pathname === '/api/chat/0/read') reads.push(Number(new URLSearchParams(request.postData()).get('through')));
    });
    await page.goto('/chat');
    await page.waitForSelector('#recent b');
    assert.equal(pages.length, 0);
    assert.equal(reads.length, 0);

    await page.click('a.chat-person[href="/chat/company"]');
    await page.waitForSelector('#newer');
    await page.waitForResponse(r => r.url().endsWith('/api/chat/0/read'));
    // 在一次完整轮询后仍应保持首屏窗口。阅读首屏时能推进个人进度。
    await page.waitForTimeout(2700);
    const rows = page.locator('#messages .chat-line');
    assert.equal(pages.length, 1);
    assert.equal(await rows.count(), 40);
    const first = Number(await rows.first().getAttribute('data-message-id'));
    assert.ok(reads[0] >= first && reads[0] < first + 40);
    await page.click('#newer');
    await rows.nth(79).waitFor();
    assert.equal(pages.length, 2);
    await page.click('#jump');
    await page.locator('#jump').filter({hasText: '首条未读'}).waitFor();
    assert.equal(await rows.count(), 40);
    assert.equal(Number(await rows.last().getAttribute('data-message-id')), ids.at(-1));
    const atLatest = reads.length;
    await page.waitForTimeout(500);
    assert.equal(reads.length, atLatest, '跳到最新不能确认未浏览的历史');
    await page.click('#jump');
    await page.waitForSelector('#newer');
    assert.ok(Number(await rows.first().getAttribute('data-message-id')) < ids.at(-40));
    await page.click('#openFinder');
    await page.fill('#findTerm', '分页回归');
    await page.click('#findForm button');
    await page.locator('.chat-match').first().click();
    await page.waitForSelector('#contextLines .is-located');
    const beforeSearchScroll = reads.length;
    await page.evaluate(() => { document.getElementById('contextScroll').scrollTop = 1000; });
    await page.waitForTimeout(500);
    assert.equal(reads.length, beforeSearchScroll);
    await page.click('#backLive');
    await page.waitForSelector('#messages .chat-line');
    await page.close();
    await sender.close();
    console.log('PASS 全员群 125 条消息按需加载、可见回执、移动端列表与检索隔离');
}

async function conversations(browser) {
    const roles = [
        ['admin', 'admin123', '陈明远'], ['hr', 'hr123', '林晓雯'], ['manager', 'manager123', '周启航'],
        ['finance', 'finance123', '沈静怡'], ['zhangwei', '123456', '张伟']
    ];
    for (const [i, current] of roles.entries()) {
        const next = roles[(i + 1) % roles.length];
        const sender = await login(browser, current[0], current[1]);
        const reader = await login(browser, next[0], next[1]);
        await reader.setViewportSize(mobile);
        const enter = async (page, name) => {
            await page.goto('/contacts?keyword=' + encodeURIComponent(name));
            assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
            await page.click('.staff-line a[href^="/chat/"]');
            await page.waitForSelector('#chatBody');
        };
        const text = '跟进事项 ' + randomUUID().slice(0, 8);
        await enter(sender, next[2]);
        await sender.fill('#chatBody', text);
        await sender.press('#chatBody', 'Enter');
        const sent = sender.locator('#messages .chat-line.mine').filter({hasText: text});
        await sent.locator('small.unread').waitFor();
        await enter(reader, current[2]);
        const received = reader.locator('#messages .chat-line').filter({hasText: text});
        await received.waitFor();
        await sent.locator('small').filter({hasText: '已读'}).waitFor();
        await received.locator('.line-task').click();
        await reader.waitForSelector('#title');
        assert.equal(await reader.inputValue('#title'), text);
        await reader.close();
        await sender.goto('/chat/company');
        await sender.waitForSelector('#messages .chat-line');
        await sender.fill('#chatBody', text);
        await sender.click('#compose button');
        await sender.locator('#messages .chat-line.mine').filter({hasText: text}).waitFor();
        await sender.close();
        console.log('PASS', current[0], '群聊发言及私聊 →', next[0], '手机接收、阅读回执与转任务');
    }
}

async function approvalChat(browser) {
    const applicant = await login(browser, 'zhangwei', '123456');
    const manager = await login(browser, 'manager', 'manager123');
    const title = '会务费报销 ' + randomUUID().slice(0, 8);
    const reason = '发票抬头有误，请更正';
    const groupLink = 'a.chat-person[href="/chat/company"]';
    const approvalLink = 'a.chat-person[href="/chat/approvals"]';
    const inbox = manager.locator(approvalLink);
    await manager.goto('/chat/company');
    await manager.waitForSelector(groupLink);
    // 经理可能已经有其他待办，只校验新申请带来的增量。
    const unread = Number((await inbox.locator('b').allTextContents())[0] || 0);
    await applicant.goto('/applications/new/expense');
    await applicant.fill('#title', title);
    await applicant.fill('#reason', '报销客户交流会的会务费用');
    await applicant.fill('#amount', '86.50');
    await applicant.click('[data-application] button[type=submit]');
    await applicant.waitForURL(/\/applications\/\d+$/);
    const path = new URL(applicant.url()).pathname;

    // 申请人停留在全员群，审批结果应单独到达，且不打断输入。
    await applicant.goto('/chat/company');
    const group = applicant.locator(groupLink);
    const results = applicant.locator(approvalLink);
    await group.waitFor();
    await applicant.fill('#chatBody', '尚未发出的群消息');

    await inbox.locator('b').filter({hasText: new RegExp('^' + (unread + 1) + '$')}).waitFor();
    assert.match(await inbox.innerText(), /OA 审批/);
    assert.equal(await manager.locator('#messages .approval-result').count(), 0);
    await inbox.click();
    const task = manager.locator('#messages .chat-line').filter({hasText: title});
    const card = task.locator('.approval-result');
    const id = await task.getAttribute('data-message-id');
    assert.ok(id);
    await card.locator('button[value=reject]').click();
    const dialog = manager.locator('#chatDecision');
    await dialog.locator('textarea').fill(reason);
    await dialog.locator('button[type=submit]').click();
    await dialog.waitFor({state: 'hidden'});
    await card.filter({hasText: '已驳回'}).waitFor();
    assert.equal(await task.getAttribute('data-message-id'), id, '审批后原卡片应就地更新');
    assert.equal(await card.locator('button[value=approve]:visible, button[value=reject]:visible').count(), 0);
    assert.equal(new URL(manager.url()).pathname, '/chat/approvals');

    await results.locator('b').filter({hasText: /^1$/}).waitFor();
    assert.match(await results.innerText(), /OA 审批/);
    assert.equal(await applicant.locator('#messages .approval-result').count(), 0);
    await results.click();
    const row = applicant.locator('#messages .chat-line').filter({hasText: title});
    await row.locator('.approval-result').waitFor();
    assert.match(await row.innerText(), /已驳回/);
    assert.ok((await row.innerText()).includes(reason));
    assert.ok(await applicant.isHidden('#compose'));
    assert.ok(await applicant.isHidden('#peerDisabled'));
    await results.locator('b').waitFor({state: 'hidden'});

    await group.click();
    await applicant.waitForSelector('#chatBody');
    assert.equal(await applicant.inputValue('#chatBody'), '尚未发出的群消息');
    await results.click();
    await row.locator('a[href="' + path + '"]').click();
    await applicant.waitForURL(baseURL + path);
    assert.ok((await applicant.innerText('#overview h1')).includes(title));
    await Promise.all([applicant.close(), manager.close()]);
    console.log('PASS 会话收到审批待办、直接驳回并更新原卡片、申请人收到结果与回执、群聊草稿和申请详情');
}

async function approvalFollowUp(browser) {
    const context = await browser.newContext({baseURL, viewport: {width: 1440, height: 900}});
    const reader = await login(context, 'wangfang', '123456');
    const applicant = await context.newPage();
    applicant.setDefaultTimeout(8000);
    applicant.on('pageerror', e => errors.push(e.message));
    const manager = await login(browser, 'manager', 'manager123');
    const reason = '客户现场会务支出' + randomUUID().slice(0, 6);
    const submit = async title => {
        await applicant.goto('/applications/new/expense');
        await applicant.fill('#title', title);
        await applicant.fill('#reason', reason);
        await applicant.fill('#amount', '65.80');
        await applicant.click('[data-application] button[type=submit]');
        await applicant.waitForURL(/\/applications\/\d+$/);
        const card = manager.locator('#messages .approval-result').filter({hasText: title});
        await card.locator('button[value=approve]').waitFor();
        return card;
    };
    const clear = async page => {
        await page.goto('/notifications?state=read');
        await page.click('form[action$="/clear-read"] button');
        await page.click('#confirmDialog button[value=confirm]');
        await page.locator('.flash-success').waitFor();
    };
    const reject = async card => {
        await card.locator('button[value=reject]').click();
        await manager.fill('#chatComment', '请附明细清单');
        await manager.click('#chatDecision button[type=submit]');
        await card.filter({hasText: '已驳回'}).waitFor();
    };
    await manager.goto('/chat/approvals');
    const title = '会场布置费用';
    const card = await submit(title);
    await card.locator('button[value=reject]').click();
    await manager.fill('#chatComment', '待补充票据说明');
    await applicant.click('form[action$="/remind"] button');
    await card.filter({hasText: '催办提醒'}).waitFor();
    assert.equal(await card.count(), 1, '同一任务催办后只展示一个操作区');
    assert.ok(await manager.locator('#chatDecision').isVisible());
    assert.equal(await manager.inputValue('#chatComment'), '待补充票据说明');
    await manager.click('#chatDecision button[type=button]');
    await manager.locator('a[href="/chat/approvals"] b').waitFor({state: 'hidden'});
    await manager.click('#openFinder');
    await manager.fill('#findTerm', reason);
    await manager.click('#findForm button');
    await manager.locator('#matches mark').filter({hasText: reason}).waitFor();
    assert.equal(await manager.locator('#matches .chat-match').count(), 1);
    await manager.click('#matches .chat-match');
    await manager.locator('#contextLines .is-located').filter({hasText: title}).waitFor();
    await clear(manager);
    await manager.goto('/chat/approvals');
    await reject(card);
    await reader.goto('/chat/approvals');
    const results = reader.locator('#messages .approval-result');
    await results.filter({hasText: title}).waitFor();
    await reader.locator('a[href="/chat/approvals"] b').waitFor({state: 'hidden'});

    // 标签页 A 暂停同步。B 清除旧结果，在 A 返回前又有新结果，卡片总数保持不变。
    await reader.evaluate(() => {
        Object.defineProperty(document, 'hidden', {value: true, configurable: true});
        document.dispatchEvent(new Event('visibilitychange'));
    });
    await clear(applicant);
    const replacement = '会场交通费用';
    await reject(await submit(replacement));
    await reader.evaluate(() => {
        delete document.hidden;
        document.dispatchEvent(new Event('visibilitychange'));
    });
    await results.filter({hasText: replacement}).waitFor();
    assert.equal(await results.filter({hasText: title}).count(), 0, '恢复同步后旧卡片必须消失');
    await Promise.all([context.close(), manager.close()]);
    console.log('PASS 催办折叠、事由搜索定位、清理后继续审批、跨标签页结果等量增删');
}

async function roomCardExpiry(browser) {
    const owner = await login(browser, 'zhangwei', '123456');
    const hr = await login(browser, 'hr', 'hr123');
    await owner.goto('/calendar/new?meeting=true&date=' + (new Date().getFullYear() + 1) + '-09-08');
    const title = '审批预约时限核对';
    await owner.fill('#title', title);
    await owner.locator('#roomList button:enabled').first().click();
    await owner.locator('#roomList button.chosen:enabled').waitFor();
    await owner.click('#eventForm button[type=submit]');
    await owner.waitForURL(/\/applications\/\d+$/);
    const sync = await (await hr.request.get('/api/chat?peer=-1')).json();
    const room = sync.batch.lines.find(line => line.result?.title === title).result;
    const expiry = room.approveUntil;
    assert.ok(expiry > Date.now());
    // 仅推进浏览器时钟，后台还没返回失效状态时也要立即撤下旧操作。
    await hr.clock.install({time: new Date(expiry - 60000)});
    await hr.goto('/chat/approvals');
    const card = hr.locator('#messages .approval-result').filter({hasText: title});
    await card.locator('button[value=approve]').click();
    await hr.locator('#chatDecision').waitFor();
    await hr.clock.fastForward(61000);
    await hr.locator('#chatDecision').waitFor({state: 'hidden'});
    assert.equal(await card.locator('button[value=approve]').count(), 0);
    assert.match(await card.innerText(), /预约失效/);
    assert.ok(await card.locator('a.panel-link').isVisible());
    const context = await browser.newContext({baseURL, storageState: await hr.context().storageState()});
    await Promise.all([owner.close(), hr.close()]);
    const reviewer = await context.newPage();
    await reviewer.clock.install({time: new Date(expiry - 60000)});
    const preview = await context.newPage();
    await Promise.all([
        reviewer.goto('/applications/' + room.applicationId),
        preview.goto('/approvals?selected=' + room.applicationId + '&keyword=' + encodeURIComponent(title))
    ]);
    for (const page of [reviewer, preview]) {
        await page.locator('[data-decision-form] [value=approve]').waitFor();
        await page.fill('#comment', '请重新核对时间');
    }
    await reviewer.clock.fastForward(61000);
    for (const page of [reviewer, preview]) {
        await page.locator('[data-room-deadline]').filter({hasText: '时段已释放'}).waitFor();
        assert.equal(await page.locator('[data-decision-form] [value=approve]').count(), 0);
        assert.ok(await page.locator('[data-decision-form] [value=return]').isVisible());
        assert.equal(await page.inputValue('#comment'), '请重新核对时间');
    }
    await context.close();
    console.log('PASS 预约到期后撤下聊天、详情和队列的通过操作，保留补正意见');
}

function checkBounds(actual, expected, stage) {
    for (const [key, value] of Object.entries(expected)) {
        assert.ok(Math.abs(actual[key] - value) <= 2, stage + ' ' + key + ' 预期 ' + value + '，实际 ' + actual[key]);
    }
}

async function afterPaint(page) {
    await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))));
}

async function arrangeComposer(page) {
    const box = page.locator('#mailComposer'), title = page.locator('#mailRestore');
    const checkPosition = async (expected, stage) => {
        await afterPaint(page);
        checkBounds(await box.boundingBox(), expected, stage);
    };
    const press = async (x, y) => {
        await page.mouse.move(x, y);
        await page.mouse.down();
    };
    const drag = async (x, y, dx, dy) => {
        await press(x, y);
        await page.mouse.move(x + dx, y + dy, {steps: 4});
        await page.mouse.up();
    };
    const initial = await box.boundingBox(), handle = await title.boundingBox();
    await drag(handle.x + handle.width / 2, handle.y + handle.height / 2, -140, -96);
    const moved = await box.boundingBox();
    checkBounds(moved, {...initial, x: initial.x - 140, y: initial.y - 96}, '拖动标题栏');
    // 从实际可见边缘按下。每次缩小一小段，同时检查对边没有跟着移动。
    for (const side of ['n', 's', 'e', 'w', 'nw', 'ne', 'sw', 'se']) {
        const {x, y, width, height} = await box.boundingBox();
        const dx = side.includes('w') ? 10 : side.includes('e') ? -10 : 0;
        const dy = side.includes('n') ? 12 : side.includes('s') ? -12 : 0;
        const fromX = x + (dx > 0 ? 3 : dx < 0 ? width - 3 : width / 2);
        const fromY = y + (dy > 0 ? 3 : dy < 0 ? height - 3 : height / 2);
        await drag(fromX, fromY, dx, dy);
        checkBounds(await box.boundingBox(), {x: x + Math.max(0, dx), y: y + Math.max(0, dy),
            width: width - Math.abs(dx), height: height - Math.abs(dy)}, '调整写信窗口 ' + side);
    }
    // 鼠标越过限制后，反向移动的第一帧就应更新窗口，不用退回越界的距离。
    const rect = await box.boundingBox(), barY = rect.y + 24;
    await press(rect.x + 70, barY);
    await page.mouse.move(16, barY);
    await checkPosition({...rect, x: 8}, '拖到视口左缘');
    await page.mouse.move(28, barY);
    await checkPosition({...rect, x: 20}, '碰到左缘后立即向右移动');
    await page.evaluate(() => window.dispatchEvent(new Event('blur')));
    await page.mouse.up();
    await checkPosition({...rect, x: 20}, '窗口失焦后保留位置');

    // 在同一次事件分发中中断，下一帧尚未绘制也不能丢掉最新坐标。
    await press(20 + 70, barY);
    await page.evaluate(() => document.addEventListener('pointermove', event => {
        event.target.dispatchEvent(new PointerEvent('pointercancel', {pointerId: event.pointerId, bubbles: true}));
    }, {once: true}));
    await page.mouse.move(44 + 70, barY);
    await page.mouse.up();
    await checkPosition({...rect, x: 44}, '绘制前收到 pointercancel 仍保留位置');

    // 拖回原处，在松手前主动释放浏览器的指针捕获。
    await press(44 + 70, barY);
    await page.evaluate(() => document.addEventListener('pointermove', event => {
        event.target.releasePointerCapture(event.pointerId);
    }, {once: true}));
    await page.mouse.move(rect.x + 70, barY);
    await afterPaint(page);
    await page.mouse.up();
    await checkPosition(rect, '提前失去指针捕获后保留位置');

    await press(rect.x + rect.width - 3, rect.y + rect.height - 3);
    await page.mouse.move(rect.x + 360, rect.y + 300);
    await checkPosition({...rect, width: 440, height: 380}, '右下角缩到最小尺寸');
    await page.mouse.move(rect.x + 372, rect.y + 312);
    await checkPosition({...rect, width: 452, height: 392}, '达到最小尺寸后立即反向放大');
    await page.keyboard.press('Escape');
    await page.mouse.up();
    await checkPosition(rect, '撤销本次缩放');

    const desktop = page.viewportSize();
    const resized = {...rect, width: rect.width + 24, height: rect.height + 16};
    await press(rect.x + rect.width - 3, rect.y + rect.height - 3);
    await page.mouse.move(resized.x + resized.width - 3, resized.y + resized.height - 3);
    await page.setViewportSize({...desktop, height: desktop.height - 1});
    await checkPosition(resized, '缩放中视口变化保留当前尺寸');
    await page.mouse.up();
    await page.setViewportSize(desktop);
    await checkPosition(resized, '视口恢复后尺寸不回弹');

    await press(resized.x + 70, resized.y + 24);
    await page.mouse.move(100, 90, {steps: 3});
    await page.keyboard.press('Escape');
    await page.mouse.up();
    await checkPosition(resized, '撤销本次拖动');

    await title.dblclick();
    await page.waitForSelector('#mailComposer.expanded');
    const large = await box.boundingBox();
    assert.ok(large.width > resized.width && large.height > resized.height);
    await title.dblclick();
    checkBounds(await box.boundingBox(), resized, '双击标题栏还原');
    await page.click('#mailMinimize');
    await page.waitForSelector('#mailComposer.minimized');
    assert.ok(await page.isHidden('#mailBody'));
    await title.click();
    await page.waitForSelector('#mailComposer:not(.minimized):not(.expanded) #mailBody');
    checkBounds(await box.boundingBox(), resized, '最小化后点击标题恢复');
    return resized;
}

async function checkMailUpdates(page, incoming, lists) {
    await page.clock.install();
    await page.goto('/mail');
    await page.waitForSelector('[data-id=inbox1]');
    const advance = async id => {
        incoming.unshift(id);
        await page.clock.fastForward(31000);
        await page.locator('#mailUnread').filter({hasText: String(incoming.length)}).waitFor();
        await page.waitForSelector('#mailIncoming');
        assert.deepEqual(lists.at(-1), ['inbox', 0, 1], '只需获取收件箱首封摘要和未读数量');
        assert.equal(await page.locator('[data-id="' + id + '"]').count(), 0);
    };

    // 手机端最小化后仍有草稿。暂不重建列表，用户可以选择查看新邮件。
    await page.click('#mailCompose');
    await page.fill('#mailBody', '待补充会议纪要');
    await page.click('#mailMinimize');
    await page.waitForSelector('#mailComposer.minimized');
    await advance('inboxNew1');
    assert.ok(await page.isVisible('#mailComposer.minimized'));
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    await page.click('#mailRestore');
    assert.equal(await page.inputValue('#mailBody'), '待补充会议纪要');
    await page.click('#mailClose');
    await page.waitForSelector('#mailComposer', {state: 'hidden'});

    await page.setViewportSize({width: 1440, height: 900});
    await page.click('#mailMore');
    await page.waitForSelector('[data-id=inbox36]');
    assert.deepEqual(lists.at(-1), ['inbox', 31, 30], '待加载的新邮件占用服务端列表位置');
    assert.equal(await page.locator('.mail-row').count(), 36);
    assert.ok(await page.isHidden('#mailMore'));
    await page.click('#mailIncoming');
    await page.waitForSelector('[data-id=inboxNew1]');
    await advance('inboxNew2');
    assert.equal(await page.locator('.mail-row').count(), 37);
    await page.click('[data-id=inbox36]');
    await page.locator('#mailContent').filter({hasText: 'inbox36'}).waitFor();
    await page.waitForSelector('#mailMark:enabled');
    const selected = await page.locator('[data-id=inbox36]').elementHandle();
    const top = () => page.locator('.mail-scroll').evaluate(node => node.scrollTop);
    const position = await top();
    assert.ok(position > 0);
    await advance('inboxNew3');
    assert.equal(await top(), position);
    assert.ok(await selected.evaluate(row => row.isConnected && row.getAttribute('aria-current') === 'true'));
    await page.click('#mailIncoming');
    await page.waitForSelector('[data-id=inboxNew3]');
    assert.equal(await page.locator('.mail-row').count(), 39);
    assert.equal(await page.getAttribute('.mail-row[aria-current]', 'data-id'), 'inbox36');
    assert.match(await page.innerText('#mailContent'), /inbox36/);
    assert.equal(await top(), 0);
    assert.ok(await page.isHidden('#mailIncoming'));

    // 首屏未操作时直接显示新信，无需手工刷新。
    await page.click('[data-folder=inbox]');
    await page.waitForSelector('[data-id=inboxNew3]');
    incoming.unshift('inboxNew4');
    await page.clock.fastForward(31000);
    await page.waitForSelector('[data-id=inboxNew4]');
    assert.ok(await page.isHidden('#mailIncoming'));
    console.log('PASS 写信最小化及翻页时检查新信，保留草稿、阅读区、已加载范围与滚动位置');
}

async function mail(browser) {
    const page = await login(browser, 'zhangwei', '123456');
    const me = {name: '张伟', email: 'zhangwei@flowoa.test'};
    const contacts = Array.from({length: 51}, (_, i) => ({
        id: i + 1, name: i === 10 ? '王芳' : '同事' + (i + 1), email: 'user' + (i + 1) + '@flowoa.test', department: '产品部'
    }));
    const lists = [], saves = [], searches = [], incoming = [];
    const row = (id, folder) => ({
        id, folder, from: folder === 'inbox' ? [contacts[0]] : [me], to: folder === 'inbox' ? [me] : [contacts[0]],
        cc: [], date: new Date().toISOString(), subject: '测试邮件 ' + id, preview: '归档清单', seen: folder !== 'inbox',
        body: '资料清单 ' + id, attachments: []
    });
    await page.route('**/api/mail/**', async route => {
        const request = route.request(), url = new URL(request.url());
        const path = url.pathname.slice('/api/mail/'.length);
        if (request.method() !== 'GET') assert.ok(request.headers()['x-csrf-token']);
        let data;
        if (path === 'session') data = {mode: 'local', self: me};
        else if (path === 'messages') {
            const folder = url.searchParams.get('folder'), offset = Number(url.searchParams.get('offset'));
            const limit = Number(url.searchParams.get('limit') || 30);
            lists.push([folder, offset, limit]);
            const added = folder === 'inbox' ? incoming.length : 0;
            const total = folder === 'drafts' ? 0 : 36 + added;
            data = {messages: Array.from({length: Math.min(limit, total - offset)}, (_, i) => {
                const index = i + offset;
                return row(index < added ? incoming[index] : folder + (index - added + 1), folder);
            }), total, drafts: saves.length ? 1 : 0, unread: incoming.length};
        } else if (path.startsWith('messages/')) {
            const id = path.split('/')[1];
            data = row(id, id.startsWith('inbox') ? 'inbox' : 'sent');
        } else if (path === 'drafts') {
            saves.push(request.postDataJSON());
            data = {id: 'draft' + saves.length, attachments: []};
        } else if (path === 'contacts/search') {
            const {page, q} = request.postDataJSON();
            searches.push(page);
            const matches = contacts.filter(c => c.name.includes(q));
            data = {contacts: matches.slice(page * 20, (page + 1) * 20), more: matches.length > (page + 1) * 20};
        } else if (path === 'contacts/resolve') {
            data = request.postDataJSON().map(term => contacts.find(c => c.name === term || c.email === term));
        } else if (path === 'contacts/11') data = contacts[10];
        else throw new Error('未预期的邮件请求 ' + path);
        await route.fulfill({json: data});
    });

    await page.goto('/mail');
    await page.waitForSelector('.mail-row');
    assert.equal(searches.length, 0);
    await page.click('[data-folder=sent]');
    await page.waitForSelector('[data-id=sent1]');
    await page.reload();
    await page.waitForSelector('[data-id=sent1]');
    assert.equal(await page.innerText('#mailTitle'), '已发送');
    await page.click('#mailMore');
    const selected = await page.locator('[data-id=sent36]').elementHandle();
    await page.click('[data-id=sent36]');
    await page.locator('#mailContent').filter({hasText: 'sent36'}).waitFor();
    assert.ok(await selected.evaluate(row => row.isConnected && row.getAttribute('aria-current') === 'true'),
        '切换阅读区无需重建邮件列表');
    const top = () => page.locator('.mail-scroll').evaluate(node => node.scrollTop);
    const before = await top(), requests = lists.length;
    await page.click('#mailCompose');
    await page.click('#mailPickTo');
    await page.locator('.contact-option').first().click();
    await page.click('#mailMoreContacts');
    await page.locator('.contact-option').nth(22).click();
    await page.fill('#mailContactQuery', '王芳');
    await page.locator('.contact-option').filter({hasText: '王芳'}).click();
    assert.equal(await page.innerText('#mailSelectedCount'), '3');
    await page.click('#mailPickDone');
    await page.fill('#mailSubject', '不应出现在浏览器地址中');
    await page.fill('#mailBody', '测试长列表存稿');
    await page.locator('#mailSaveState').filter({hasText: '已保存'}).waitFor();
    const layout = await arrangeComposer(page);
    assert.equal(await page.inputValue('#mailBody'), '测试长列表存稿');
    assert.equal(await page.locator('.mail-row').count(), 36);
    assert.equal(await page.getAttribute('.mail-row[aria-current]', 'data-id'), 'sent36');
    assert.equal(await top(), before);
    assert.equal(lists.length, requests);
    assert.deepEqual(saves.at(-1).to, [contacts[0].email, contacts[22].email, contacts[10].email]);
    assert.deepEqual(searches.slice(0, 2), [0, 1]);
    assert.equal(new URL(page.url()).search, '?folder=sent&message=sent36');
    await page.click('#mailSave');
    await page.waitForSelector('#mailComposer', {state: 'hidden'});
    assert.equal(lists.length, requests);
    await page.reload();
    await page.locator('#mailContent').filter({hasText: 'sent36'}).waitFor();
    console.log('PASS 跨页选人、保存草稿、滚动位置与已选邮件、刷新恢复文件夹和阅读区');

    const desktop = page.viewportSize();
    const resize = async size => {
        await page.setViewportSize(size);
        await afterPaint(page);
    };
    await page.click('#mailCompose');
    const box = page.locator('#mailComposer');
    checkBounds(await box.boundingBox(), layout, '刷新后重新打开写信窗口');
    await resize(mobile);
    await page.waitForSelector('#mailExpand', {state: 'hidden'});
    const rootOverflow = () => page.evaluate(() => getComputedStyle(document.documentElement).overflowY);
    assert.equal(await rootOverflow(), 'hidden', '写信时锁定背景，避免系统滚动条挤占窗口');
    checkBounds(await box.boundingBox(), {x: 0, y: 0, ...mobile}, '手机写信窗口');
    await page.click('#mailMinimize');
    await page.waitForSelector('#mailComposer.minimized');
    assert.notEqual(await rootOverflow(), 'hidden', '最小化后允许浏览邮件');
    await page.click('#mailRestore');
    await page.waitForSelector('#mailComposer:not(.minimized) #mailBody');
    checkBounds(await box.boundingBox(), {x: 0, y: 0, ...mobile}, '手机还原写信窗口');
    assert.ok(await box.evaluate(el => el.scrollWidth <= el.clientWidth + 1 && document.documentElement.scrollWidth <= innerWidth));
    await resize(desktop);
    await page.waitForSelector('#mailExpand');
    checkBounds(await box.boundingBox(), layout, '从手机切回桌面');
    await page.click('#mailClose');
    await box.waitFor({state: 'hidden'});
    console.log('PASS 写信窗口拖动、缩放、双击还原、最小化恢复、刷新记忆及手机切换');

    const navigations = [];
    const track = request => { if (request.isNavigationRequest()) navigations.push(request.url()); };
    page.on('request', track);
    const tasks = page.locator('#sidebar .nav-link[href="/tasks"]');
    await page.click('#mailCompose');
    await page.fill('#mailBody', '站内跳转保护草稿');
    await tasks.click();
    await page.locator('#mailToast').filter({hasText: '尚未保存'}).waitFor();
    assert.equal(await page.inputValue('#mailBody'), '站内跳转保护草稿');
    await page.click('#mailSave');
    await box.waitFor({state: 'hidden'});
    await tasks.click();
    await page.waitForURL('**/tasks');
    await page.goBack();
    await page.locator('#mailContent').filter({hasText: 'sent36'}).waitFor();
    await page.click('#mailCompose');
    checkBounds(await box.boundingBox(), layout, '无刷新返回邮箱保留窗口位置');
    assert.equal(await page.inputValue('#mailBody'), '');
    await page.click('#mailClose');
    await box.waitFor({state: 'hidden'});
    page.off('request', track);
    assert.deepEqual(navigations, []);
    console.log('PASS 切换模块保护未存草稿、无刷新返回阅读区和重新初始化写信窗口');

    // 不按回车，直接从输入框转到通讯录。失焦请求解析出的地址应进入同一份已选名单。
    await page.click('#mailCompose');
    for (const [kind, index] of [['To', 0], ['Cc', 2]]) {
        if (kind === 'Cc') await page.click('#mailShowCc');
        await page.fill('#mail' + kind, contacts[index].email);
        await page.click('#mailPick' + kind);
        const checks = page.locator('#mailOptions input');
        await checks.first().waitFor();
        assert.equal(await page.innerText('#mailSelectedCount'), '1');
        assert.ok(await checks.nth(index).isChecked());
        await checks.nth(index + 1).check();
        await page.click('#mailPickDone');
    }
    await page.locator('#mailSaveState').filter({hasText: '已保存'}).waitFor();
    assert.deepEqual(saves.at(-1).to, contacts.slice(0, 2).map(p => p.email));
    assert.deepEqual(saves.at(-1).cc, contacts.slice(2, 4).map(p => p.email));
    await page.fill('#mailTo', contacts.slice(4, 27).map(p => p.name).join(','));
    await page.press('#mailTo', 'Enter');
    await page.locator('.mail-tag').nth(26).waitFor();
    await page.fill('#mailTo', contacts.slice(27, 50).map(p => p.name).join(','));
    await page.click('#mailPickTo');
    await page.waitForSelector('#mailLimit');
    await page.click('#mailMoreContacts');
    await page.locator('.contact-option').nth(39).waitFor();
    await page.click('#mailMoreContacts');
    const checks = page.locator('#mailOptions input');
    await checks.nth(50).waitFor();
    assert.ok(await checks.nth(50).isDisabled());
    assert.ok(await checks.nth(2).isEnabled(), '允许从抄送移到收件人');
    await checks.first().uncheck();
    assert.ok(await checks.nth(50).isEnabled());
    await page.click('#mailPickCancel');
    await page.fill('#mailCc', contacts[50].email);
    await page.press('#mailCc', 'Enter');
    await page.locator('#mailEditError').filter({hasText: '50 人'}).waitFor();
    assert.equal(await page.locator('.mail-tag').count(), 50);
    await page.fill('#mailCc', '');
    await page.click('#mailSave');
    await box.waitFor({state: 'hidden'});
    assert.equal(saves.at(-1).to.length + saves.at(-1).cc.length, 50);
    console.log('PASS 手输地址后连续选人、收件抄送合计上限、跨栏转移和取消保留');

    await page.setViewportSize(mobile);
    await page.goto('/mail?composeTo=11');
    await page.locator('.mail-tag').filter({hasText: '王芳'}).waitFor();
    assert.equal(new URL(page.url()).search, '');
    await page.click('#mailClose');
    await page.click('[data-id=inbox2]');
    await page.waitForSelector('.mail-workspace.reading');
    await page.goBack();
    await page.waitForSelector('.mail-workspace:not(.reading)');
    assert.equal(new URL(page.url()).pathname, '/mail');
    await page.click('[data-id=inbox3]');
    await page.click('#mailBack');
    await page.waitForSelector('.mail-workspace:not(.reading)');
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true);
    console.log('PASS 通讯录写信、手机系统后退与工具栏返回（模拟邮件接口）');
    await checkMailUpdates(page, incoming, lists);
    await page.close();
}

(async () => {
    const browser = await chromium.launch(process.env.CHROME_PATH
        ? {executablePath: process.env.CHROME_PATH} : {channel: 'chrome'});
    try {
        await mail(browser);
        await chatWatermark(browser);
        await chat(browser);
        await conversations(browser);
        await approvalChat(browser);
        await approvalFollowUp(browser);
        await roomCardExpiry(browser);
        assert.deepEqual(errors, []);
    } finally { await browser.close(); }
})().catch(e => { console.error(e); process.exitCode = 1; });
