// 仅针对使用独立数据库和 Redis 的本机演示实例。脚本会创建并审批、撤回测试单。
const assert = require('node:assert/strict');
const { chromium } = require('playwright-core');
const baseURL = process.env.OA_E2E_URL;
assert.match(baseURL || '', /^http:\/\/127\.0\.0\.1:\d+$/);
assert.notEqual(new URL(baseURL).port, '8090', '不能在日常开发实例上运行写入测试');
const approveRoom = require('./room-approval.cjs');
const errors = [];
const title = '浏览器审批回归 ' + Date.now();

async function login(browser, username, password) {
    const page = await browser.newPage({ baseURL, viewport: { width: 1440, height: 900 } });
    page.setDefaultTimeout(6500);
    page.on('pageerror', error => errors.push(error.message));
    page.on('response', r => {
        if (r.status() >= 400) errors.push(r.status() + ' ' + r.url());
    });
    await page.goto('/login');
    await page.fill('#username', username);
    await page.fill('#password', password);
    await page.click('.login-submit');
    await page.waitForURL('**/dashboard');
    return page;
}

async function submit(page, description) {
    await page.goto('/applications/new/expense');
    assert.match(await page.inputValue('[name=submissionId]'), /^[a-f0-9-]{36}$/);
    await page.fill('#title', description);
    await page.fill('#reason', '测试用报销，仅写入隔离库');
    await page.fill('#amount', '35.60');
    await page.click('[data-application] button[type=submit]');
    await page.waitForURL(/\/applications\/\d+$/);
    return new URL(page.url()).pathname;
}

async function approve(page, path) {
    await page.goto(path);
    await page.fill('#comment', '核验通过');
    await page.click('#decision button[value=approve]');
    await page.locator('.flash-success').waitFor();
}

async function checkWorkspace(owner, manager, finance) {
    const unique = Date.now();
    const subject = '杭州客户回访差旅报销';
    const invoice = 'HZ' + unique;
    const proof = { name: '差旅清单.pdf', mimeType: 'application/pdf', buffer: Buffer.from('%PDF-1.4\n%%EOF\n') };
    await owner.goto('/applications/new/expense');
    await owner.fill('#title', subject);
    await owner.click('#addLine');
    await owner.fill('[data-key=item]', '往返高铁');
    await owner.fill('[data-key=price]', '268.50');
    await owner.fill('[data-key=invoice]', invoice);
    await owner.click('#addLine');
    await owner.locator('[data-key=item]').last().fill('市内交通');
    await owner.locator('[data-key=price]').last().fill('46.08');
    assert.equal(await owner.inputValue('#amount'), '314.58');
    await owner.setInputFiles('#uploads', proof);
    await owner.click('#saveDraft');
    await owner.waitForURL('**/applications/drafts');
    await owner.locator('.draft-link').filter({ hasText: subject }).first().click();
    assert.equal(await owner.inputValue('#amount'), '314.58');
    assert.match(await owner.locator('.file-picker').innerText(), /差旅清单.pdf/);
    const reasonError = owner.locator('.form-field:has(#reason) .field-error');
    await owner.fill('#reason', '请假三天 ');
    await owner.locator('#reason').blur();
    assert.equal(await owner.innerText('#reasonCount'), '4 / 2000');
    assert.match(await reasonError.innerText(), /5 个字符/);
    await owner.fill('#reason', '杭州客户现场回访，申请报销往返交通费。');
    assert.ok(await reasonError.isHidden());
    assert.doesNotMatch(await owner.innerText('#reasonHint'), /至少/);
    await owner.click('[data-application] button[type=submit]');
    await owner.waitForURL(/\/applications\/\d+$/);
    const original = new URL(owner.url()).pathname;
    await owner.click('form[action$="/remind"] button');
    await owner.locator('form[action$="/remind"] button:disabled').waitFor();
    await owner.locator('.flash-success').waitFor();
    assert.ok(await owner.locator('form[action$="/remind"] button').isDisabled());
    await manager.goto('/approvals?keyword=' + encodeURIComponent(subject));
    await manager.locator('.task-link').filter({hasText: subject}).first().waitFor();
    await checkDecisionFeedback(manager);
    await manager.goto(original);
    assert.match(await manager.locator('.detail-items').innerText(), /往返高铁/);
    assert.equal(await manager.locator('.attachments a').count(), 0);
    await approve(manager, original);
    await finance.goto(original);
    const [attachment] = await Promise.all([finance.waitForEvent('download'), finance.click('.attachments a')]);
    assert.equal(attachment.suggestedFilename(), proof.name);
    await checkDecisionFeedback(finance);
    await finance.fill('#comment', '请补充出差日期');
    await finance.click('#decision button[value=return]');
    await finance.locator('.flash-success').waitFor();
    await owner.goto('/dashboard');
    const correction = owner.locator('.awaiting a[href$="/revise"]').filter({ hasText: subject });
    assert.match(await correction.innerText(), /补正申请/);
    await correction.click();
    assert.match(await owner.locator('.form-main').innerText(), /请补充出差日期/);
    assert.equal(await owner.inputValue('#amount'), '314.58');
    await owner.fill('#reason', '12 月 22 日杭州客户现场回访，申请报销往返交通费。');
    await owner.setInputFiles('#uploads', proof);
    await owner.click('[data-application] button[type=submit]');
    await owner.waitForURL(/\/applications\/\d+$/);
    const revised = new URL(owner.url()).pathname;
    assert.notEqual(revised, original);
    assert.match(await owner.locator('.business-summary').innerText(), /查看上一版/);
    await approve(manager, revised);
    await approve(finance, revised);
    await owner.goto('/dashboard');
    assert.match(await owner.locator('.recent-row[href="' + revised + '"]').innerText(), /待登记回执/);
    await finance.goto('/todos?kind=payment');
    await finance.locator('.todo-entry').filter({hasText: subject}).first().click();
    await finance.waitForURL(/payments\?keyword=/);
    const row = finance.locator('.payment-row').filter({ hasText: subject }).first();
    await row.locator('[name=receipt]').fill('xx');
    await row.locator('[name=receipt]').blur();
    assert.match(await row.locator('.field-error').innerText(), /付款回执号/);
    await row.locator('[name=receipt]').fill('PAY-' + unique);
    assert.ok(await row.locator('.field-error').isHidden());
    await row.locator('button').click();
    await finance.click('#confirmDialog button[value=confirm]');
    await finance.waitForURL('**/payments?paid=true');
    assert.match(await finance.locator('.desk-list').innerText(), new RegExp('PAY-' + unique));
    await owner.goto(revised);
    assert.match(await owner.locator('.business-summary').innerText(), /已付款/);
    await owner.goto(original);
    assert.match(await owner.locator('.business-summary').innerText(), /新版申请/);
    await owner.goto('/applications/drafts');
    assert.equal(await owner.locator('.draft-link').filter({ hasText: subject }).count(), 0);

    await owner.goto('/calendar?date=2027-01-06');
    await owner.click('.day-agenda a[href*="/leave"]');
    assert.equal(await owner.inputValue('#startDate'), '2027-01-06');
    await owner.fill('#title', '调休安排');
    await owner.fill('#reason', '项目上线后调休一天');
    await owner.click('[data-application] button[type=submit]');
    await owner.waitForURL(/\/applications\/\d+$/);
    await owner.goto('/calendar?date=2027-01-06');
    assert.match(await owner.locator('.day-agenda').innerText(), /调休安排/);
    await owner.click('.day-agenda a[href*="/trip"]');
    await owner.locator('.conflict-hint').waitFor();
    for (const width of [375, 768, 1280]) {
        await owner.setViewportSize({ width, height: 844 });
        for (const url of ['/dashboard', '/calendar', revised, '/applications/new/procurement']) {
            await owner.goto(url);
            assert.ok(await owner.evaluate(() => document.documentElement.scrollWidth <= innerWidth), width + ' ' + url);
        }
    }
    console.log('PASS 草稿、明细、附件、催办、补正重提、付款登记、行程重叠与窄屏布局');
}

async function checkDecisionFeedback(page) {
    const form = page.locator('form[data-decision-form]');
    const error = form.locator('.field-error');
    await form.locator('button[value=return]').click();
    assert.match(await error.innerText(), /补正/);
    assert.doesNotMatch(await error.innerText(), /驳回/);
    await form.locator('button[value=reject]').click();
    assert.match(await error.innerText(), /驳回/);
    await form.locator('[name=comment]').fill('请补交相关票据');
    assert.ok(await error.isHidden());
}

async function checkCollaboration(browser, owner, manager, finance, admin) {
    const [finance2, hr, recipient] = await Promise.all([
        login(browser, 'finance2', 'finance123'), login(browser, 'hr', 'hr123'), login(browser, 'lina', '123456')
    ]);
    const pick = (page, selector, name) => page.locator(selector).evaluate((select, name) => {
        const option = [...select.options].find(o => o.value === name || o.text.includes(name));
        if (!option) throw new Error('未找到选项 ' + name);
        select.tomselect.setValue(option.value);
    }, name);
    await admin.goto('/workflow/EXPENSE/edit');
    const jointHint = admin.locator('#stepRows [data-joint-hint]').nth(1);
    assert.ok(await jointHint.isHidden());
    assert.ok(await admin.locator('#thresholdHint').isHidden());
    await admin.fill('#threshold', '1000');
    assert.ok(await admin.locator('#thresholdHint').isVisible());
    await admin.fill('#description', '部门经理核实业务，财务共同复核。单笔满 1,000 元需追加预算终审。');
    await pick(admin, '#stepRows .step-row:nth-child(2) select[data-mode]', 'ALL');
    assert.ok(await jointHint.isVisible());
    await admin.click('#addStep');
    const row = '#stepRows .step-row:nth-child(3) ';
    await admin.fill(row + 'input[aria-label="节点名称"]', '预算终审');
    await pick(admin, row + 'select[aria-label="审批角色"]', 'ADMIN');
    await pick(admin, row + 'select[data-route]', 'HIGH');
    await pick(admin, '#person', '张伟');
    await admin.fill('#trialValue', '1000');
    await admin.click('#trial');
    await admin.locator('#trialResult li').last().waitFor();
    assert.match(await admin.innerText('#trialResult'), /财务审核.*全员会签 2 人/);
    assert.match(await admin.innerText('#trialResult'), /预算终审/);
    await admin.click('button[type=submit].btn-primary.btn-lg');
    await admin.waitForURL('**/workflow');
    await admin.goto('/workflow/EXPENSE/edit');
    assert.ok(await admin.locator('.version-card details').count() >= 2);

    await owner.goto('/applications/new/expense');
    await owner.fill('#title', '上海客户回访差旅费');
    await owner.fill('#reason', '客户现场需求调研，往返高铁及住宿费用。');
    await owner.fill('#amount', '999.99');
    assert.equal(await owner.locator('#flowPreview li:visible').count(), 2);
    await owner.fill('#amount', '1000');
    assert.equal(await owner.locator('#flowPreview li:visible').count(), 3);
    await owner.locator('.cc-picker .ts-control input').fill('李娜');
    await owner.locator('.cc-picker .option').filter({hasText: '李娜'}).click();
    await owner.locator('#title').click();
    assert.match(await owner.innerText('#routeMatch'), /加审 · 1000 ≥ 1000/);
    await owner.click('[data-application] button[type=submit]');
    await owner.waitForURL(/\/applications\/\d+$/);
    const path = new URL(owner.url()).pathname;
    await recipient.goto('/copies?unread=true');
    assert.match(await recipient.innerText('main'), /首次查阅时间/);
    await recipient.locator('.draft-link').filter({hasText: '上海客户回访差旅费'}).first().click();
    await recipient.locator('.copy-summary').waitFor();
    assert.doesNotMatch(await recipient.innerText('main'), /客户现场需求调研|1,000|去审批/);
    await owner.reload();
    assert.match(await owner.innerText('.cc-receipt'), /已读/);

    await manager.goto(path);
    await manager.click('#collaboration details:first-child summary');
    await pick(manager, '#position', 'AFTER');
    await manager.click('#position + .ts-wrapper .ts-control');
    const choices = manager.locator('.ts-dropdown:visible [data-selectable]');
    assert.deepEqual(await choices.evaluateAll(items => items.map(i => i.dataset.value)), ['BEFORE', 'AFTER']);
    await manager.keyboard.press('Escape');
    await pick(manager, '#signer', '林晓雯');
    await manager.fill('#signReason', '请核实本次差旅的出勤记录。');
    await manager.click('#signerForm button[type=submit]');
    await manager.locator('.flash-success').waitFor();
    await approve(manager, path);
    await approve(hr, path);
    await approve(finance, path);
    await finance2.goto(path);
    assert.match(await finance2.innerText('.timeline'), /会签 1\/2/);
    await approve(finance2, path);
    await approve(admin, path);
    await owner.goto(path);
    assert.match(await owner.innerText('.detail-status'), /已通过/);
    await recipient.goto('/copies?unread=true');
    assert.equal(await recipient.locator('.draft-link').filter({hasText: '上海客户回访差旅费'}).count(), 0);
    assert.doesNotMatch(await recipient.innerText('main'), /首次查阅时间/);
    const second = await submit(owner, '前加签与抄送回归');
    await manager.goto(second);
    await manager.click('#collaboration details:last-child summary');
    await manager.locator('#copyForm .ts-control input').fill('李娜');
    await manager.locator('#copyForm .option').filter({hasText: '李娜'}).click();
    await manager.locator('#copyForm label').first().click();
    await manager.click('#copyForm button[type=submit]');
    await manager.locator('.flash-success').waitFor();
    await manager.click('#collaboration details:first-child summary');
    await pick(manager, '#signer', '林晓雯');
    await manager.fill('#signReason', '请先核实考勤');
    await manager.click('#signerForm button[type=submit]');
    await manager.waitForURL('**/approvals');
    await approve(hr, second);
    await approve(manager, second);
    assert.match(await manager.innerText('.cc-receipt'), /李娜/);
    await owner.goto(second);
    await owner.click('.withdraw-box button');
    await owner.click('#confirmDialog button[value=confirm]');
    await owner.locator('.flash-success').filter({hasText: '申请已撤回'}).waitFor();
    await admin.goto('/workflow/EXPENSE/edit');
    for (const page of [owner, admin, recipient]) {
        await page.setViewportSize({width: 375, height: 812});
        assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    }
    console.log('PASS 流程试算、分支预览、前后加签、财务会签、抄送收件与回执');
}

async function checkChat(owner, guest, other) {
    // 前面的真实审批已产生个人待办和结果，私聊和群聊的已读不能改变这部分未读。
    const approvals = new Map();
    for (const page of [owner, guest, other]) {
        const {chats} = await (await page.request.get('/api/chat')).json();
        assert.deepEqual(chats.map(c => c.peer.id), [0, -1]);
        assert.equal(chats[1].peer.name, 'OA 审批');
        approvals.set(page, chats[1].unread);
    }
    const text = '你收到评审资料了吗？<b>测试</b>';
    const reply = '已收到，明天一起核对。';
    await owner.goto('/contacts');
    assert.doesNotMatch(await owner.innerText('main'), /邀请开会/);
    await owner.locator('.staff-line').filter({hasText: '周启航'}).getByText('发消息').click();
    await owner.waitForURL(/\/chat\/\d+$/);
    const direct = new URL(owner.url()).pathname;
    const fromOwner = '#recent a[href="/chat/' + await owner.getAttribute('#chat', 'data-actor') + '"]';
    await owner.fill('#chatBody', text);
    await owner.press('#chatBody', 'Enter');
    await owner.locator('.mine .bubble').filter({hasText: text}).first().waitFor();
    assert.equal(await owner.locator('.bubble b').count(), 0);
    await other.goto('/chat');
    await other.locator('#recent a[href="/chat/company"]').waitFor();
    assert.deepEqual(await other.locator('#recent a').evaluateAll(links => links.map(a => a.getAttribute('href'))),
        ['/chat/company', '/chat/approvals']);
    await checkApprovalBadge(other, approvals.get(other));
    assert.doesNotMatch(await other.innerText('main'), /评审资料/);
    await guest.setViewportSize({width: 375, height: 812});
    await guest.goto('/chat');
    assert.equal(await guest.innerText(fromOwner + ' b'), '1');
    await guest.locator(fromOwner + ' strong').filter({hasText: '张伟'}).click();
    await guest.locator('.bubble').filter({hasText: text}).first().waitFor();
    assert.ok(await guest.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    const replyRead = owner.waitForResponse(r => new URL(r.url()).pathname === '/api' + direct + '/read',
        {timeout: 10000});
    await guest.fill('#chatBody', reply);
    await guest.click('#compose button');
    await owner.locator('.bubble').filter({hasText: reply}).first().waitFor({timeout: 10000});
    await owner.locator('.mine small').filter({hasText: '已读'}).first().waitFor();
    assert.equal((await replyRead).status(), 204);
    await owner.reload();
    await owner.locator('.bubble').filter({hasText: reply}).first().waitFor();
    const row = owner.locator('[data-message-id]').filter({hasText: reply}).last();
    await row.hover();
    await row.locator('.line-task').click();
    assert.equal(await owner.inputValue('#title'), reply);
    assert.equal(await owner.locator('#assigneeId option').count(), 2);
    await owner.click('.work-editor button[type=submit]');
    await owner.locator('.work-from a').click();
    await owner.locator('#chatContext .bubble').filter({hasText: reply}).first().waitFor();
    await guest.click('.return-chats');
    await guest.locator('.chat-person').first().waitFor();
    assert.equal(await guest.locator('#recent a:not([href="/chat/approvals"]) b').count(), 0);
    await checkApprovalBadge(guest, approvals.get(guest));
    console.log('PASS 通讯录私聊、跨账号收发、历史、已读、文本转义与移动端返回');
    await checkCompanyChat(owner, guest, other, direct, fromOwner, approvals);
}

async function checkApprovalBadge(page, count) {
    const link = page.locator('#recent a[href="/chat/approvals"]');
    assert.equal(await link.locator('strong').innerText(), 'OA 审批');
    assert.deepEqual(await link.locator('b').allTextContents(), count ? [String(count)] : []);
}

async function checkCompanyChat(owner, guest, other, direct, fromOwner, approvals) {
    const group = '#recent a[href="/chat/company"]';
    const text = '全员季度分享会 <b>周五</b>';
    const personal = '周五记得带上评审资料。';
    const unread = async page => {
        const {chat} = await (await page.request.get('/api/notifications/unread-count')).json();
        return chat - approvals.get(page);
    };
    const send = async body => {
        await owner.fill('#chatBody', body);
        await owner.click('#compose button');
        await owner.locator('#messages .mine .bubble').filter({hasText: body}).waitFor();
    };
    await other.goto('/dashboard');
    await owner.setViewportSize({width: 1440, height: 900});
    await owner.goto(direct);
    await send(personal);
    await owner.goto('/chat');
    await owner.locator('.chat-room h2').filter({hasText: '全员群'}).waitFor();
    assert.equal(await owner.locator('#recent a').first().getAttribute('href'), '/chat/company');
    await send(text);
    const receipt = owner.locator('#messages .mine').filter({hasText: text}).locator('[data-sent]');
    assert.equal(await receipt.innerText(), '未读');
    assert.equal(await unread(owner), 0);

    // 手机只看会话列表时，不应提前确认任何消息。
    await guest.goto('/chat');
    await guest.locator(group + ' b').waitFor();
    assert.equal(await guest.locator('#recent a:not([href="/chat/approvals"]) b').count(), 2);
    assert.equal(await guest.innerText(group + ' b'), '1');
    assert.equal(await guest.innerText(fromOwner + ' b'), '1');
    await checkApprovalBadge(guest, approvals.get(guest));
    assert.equal(await guest.innerText('.mobile-dock [data-chat-badge]'), String(approvals.get(guest) + 2));
    const read = guest.waitForResponse(r => new URL(r.url()).pathname === '/api/chat/0/read');
    await guest.click(group);
    assert.equal((await read).status(), 204);
    const row = guest.locator('#messages [data-message-id]').filter({hasText: text});
    assert.match(await row.innerText(), /张伟/);
    assert.equal(await row.locator('.bubble b, .line-task').count(), 0);
    assert.ok(await guest.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    assert.equal(await unread(guest), 1);
    assert.equal(await unread(other), 1);
    await owner.evaluate(() => document.dispatchEvent(new Event('visibilitychange')));
    await receipt.filter({hasText: /1\s*人已读/}).waitFor();
    await guest.click('.return-chats');
    await guest.locator(fromOwner + ' b').waitFor();
    assert.equal(await guest.locator(group + ' b').count(), 0);
    const directRead = guest.waitForResponse(r => /\/api\/chat\/[1-9]\d*\/read$/.test(r.url()));
    await guest.locator(fromOwner).filter({hasText: personal}).click();
    assert.equal((await directRead).status(), 204);
    assert.equal(await unread(guest), 0);
    await send('分享会地点调整到三楼。');
    await guest.click('.return-chats');
    await guest.locator(group + ' b').waitFor();
    assert.equal(await unread(guest), 1);
    assert.equal(await unread(other), 2);
    const anchor = await receipt.getAttribute('data-sent');
    await other.setViewportSize({width: 1440, height: 900});
    await other.goto('/chat/company?messageId=' + anchor);
    await other.locator('#chatContext .is-located').filter({hasText: text}).waitFor();
    await other.locator('#backLive').filter({hasText: '2 条未读'}).waitFor();
    assert.equal(await unread(other), 2);
    const back = other.waitForResponse(r => new URL(r.url()).pathname === '/api/chat/0/read');
    await other.click('#backLive');
    assert.equal((await back).status(), 204);
    assert.equal(await unread(other), 0);
    for (const [page, count] of approvals) await checkApprovalBadge(page, count);
    console.log('PASS 默认全员群、发送人、文本转义、跨账号已读和群聊与单聊独立计数');
}

async function checkMeetingActions(owner, guest, other, path, day) {
    const title = '核对首批设备验收单';
    await owner.goto(path);
    await owner.locator('.minutes-links a[href$="/minutes"]').click();
    await owner.fill('#minutesContent', '商定按交付清单验收，技术部负责核对设备。');
    await owner.click('button[value=publish]');
    await owner.click('#confirmDialog button[value=confirm]');
    await owner.locator('.minutes-text').waitFor();
    await guest.goto(path + '/minutes');
    assert.match(await guest.innerText('.minutes-text'), /按交付清单验收/);
    await owner.locator('.minutes-sidebar a[href^="/tasks/new"]').click();
    await owner.fill('#title', title);
    await owner.locator('#assigneeId').evaluate(el => el.tomselect.setValue(
        Array.from(el.options).find(o => o.textContent.includes('周启航')).value));
    await owner.fill('#dueDate', day.replaceAll('-', ''));
    await owner.fill('#dueTime', '1630');
    await owner.click('.work-editor button[type=submit]');
    await owner.waitForURL(/\/tasks\/\d+$/);
    const task = new URL(owner.url()).pathname;
    await guest.goto('/todos?kind=task');
    assert.match(await guest.innerText('main'), /核对首批设备验收单/);
    const search = '/search?type=tasks&q=' + encodeURIComponent(title);
    await owner.goto(search);
    await owner.locator('main a[href="' + task + '"]').waitFor();
    await other.goto(search);
    assert.equal(await other.locator('a[href="' + task + '"]').count(), 0);
    await guest.setViewportSize({width: 375, height: 812});
    await guest.goto('/calendar?date=' + day);
    await guest.locator('.day-agenda a[href="' + task + '"]').click();
    await guest.click('button[value=start]');
    await guest.locator('.work-state[data-state=DOING]').waitFor();
    await guest.fill('textarea[name=note]', '已与仓储核对数量');
    await guest.click('button[value=comment]');
    await guest.locator('.work-history article').filter({hasText: '已与仓储核对数量'}).waitFor();
    assert.ok(await guest.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    await guest.click('button[value=complete]');
    await guest.locator('.work-state[data-state=DONE]').waitFor();
    await guest.goto('/todos?kind=task');
    assert.doesNotMatch(await guest.innerText('main'), /核对首批设备验收单/);
    await owner.goto(path + '/minutes');
    assert.match(await owner.innerText('.minutes-task'), /已完成/);
    await guest.setViewportSize({width: 1440, height: 920});
    console.log('PASS 发布纪要、指派行动项、权限过滤、待办日历同步、手机更新与办结');
}

async function checkBulletin(admin, owner) {
    const title = '会议室使用规范';
    const closeReader = async page => {
        const sidebar = await page.locator('#sidebar').elementHandle();
        const reader = await page.locator('#noticeReader[open]').elementHandle();
        await page.keyboard.press('Escape');
        await page.waitForFunction(node => !node.isConnected, reader);
        assert.ok(await sidebar.evaluate(node => node.isConnected), '关闭公告应保留侧栏');
    };
    await admin.goto('/dashboard');
    await admin.click('.topbar a[href="/notifications"]');
    await admin.click('main a[href="/bulletins/new"]');
    await admin.fill('#title', title);
    await admin.fill('#content', '请按实际使用时间预约，会议结束后及时释放会议室。');
    await admin.check('input[name=scope][value=all]');
    assert.ok(await admin.locator('#signatureHint').isHidden());
    await admin.click('.bulletin-settings .switch-track');
    assert.ok(await admin.locator('#signatureHint').isVisible());
    await admin.click('#bulletinForm button[type=submit]');
    await admin.click('#confirmDialog button[value=confirm]');
    await admin.waitForURL('**/notifications?scope=sent');
    const sent = admin.locator('.notification-title a[data-notice]').filter({hasText: title});
    const link = await sent.getAttribute('href');
    assert.match(link, /^\/bulletins\/\d+$/);

    await owner.goto('/dashboard');
    assert.equal(await owner.locator('.desk-bulletins, .sidebar a[href="/bulletins"], .sidebar a[href="/notifications"]').count(), 0);
    await owner.click('.topbar a[href="/notifications"]');
    await owner.waitForURL('**/notifications');
    assert.equal(await owner.locator('a[href="/bulletins/new"]').count(), 0);
    const received = owner.locator('.notification-title a[data-notice]').filter({hasText: title});
    await received.click();
    await owner.locator('#noticeReader[open] #sign button').waitFor();
    assert.equal(new URL(owner.url()).pathname, '/notifications');
    assert.match(await owner.innerText('#noticeReader .bulletin-body'), /释放会议室/);
    await closeReader(owner);
    assert.equal(await owner.locator('.notification-item.unread').filter({hasText: title}).count(), 0);

    await owner.goto('/todos?kind=bulletin');
    await owner.locator('main a[href="' + link + '"]').click();
    await owner.locator('#noticeReader[open] #sign button').waitFor();
    await closeReader(owner);
    await owner.setViewportSize({width: 375, height: 812});
    await owner.goto('/bulletins?state=pending&keyword=' + encodeURIComponent(title));
    assert.equal(new URL(owner.url()).searchParams.get('scope'), 'received');
    assert.equal(await owner.inputValue('.mail-filters input[type=search]'), title);
    const filtered = owner.url();
    await received.click();
    await owner.click('#noticeReader #sign button');
    await owner.click('#confirmDialog button[value=confirm]');
    await owner.locator('#noticeReader .bulletin-receipt strong').filter({hasText: '已签收'}).waitFor();
    assert.ok(await owner.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    await closeReader(owner);
    assert.equal(owner.url(), filtered);
    assert.equal(await received.count(), 0);
    await owner.goto('/todos?kind=bulletin');
    assert.equal(await owner.locator('main a[href="' + link + '"]').count(), 0);
    await sent.click();
    assert.match(await admin.innerText('#noticeReader #progress'), /已签收 1/);
    await admin.click('#progress a[href*="state=signed"]');
    await admin.locator('#progress .bulletin-person').filter({hasText:'张伟'}).waitFor();
    const search = '/search?type=bulletins&q=' + encodeURIComponent(title);
    await owner.goto(search);
    await owner.locator('main a[href="' + link + '"]').click();
    await owner.locator('#noticeReader[open] .bulletin-body').waitFor();
    await closeReader(owner);
    await admin.locator('details:has(#reason) summary').click();
    await admin.fill('#reason', '会议室规则更新');
    await admin.click('form:has(#reason) button[type=submit]');
    await admin.click('#confirmDialog button[value=confirm]');
    await admin.locator('#noticeReader .reader-status.done').filter({hasText: '已撤回'}).waitFor();
    await closeReader(admin);
    await owner.reload();
    assert.equal(await owner.locator('main a[href="' + link + '"]').count(), 0);
    await owner.setViewportSize({width: 1440, height: 920});
    console.log('PASS 铃铛入口、消息与公告共用列表、原文抽屉、移动签收、进度和撤回');
}

async function checkPlanner(owner, guest, other, hr) {
    const day = (new Date().getFullYear() + 1) + '-03-08';
    const title = '供应商交付计划评审';
    const slot = '/calendar/new?meeting=true&date=' + day;
    const submit = async page => {
        await page.click('#eventForm button[type=submit]');
        await page.waitForURL(/\/calendar\/events\/\d+$/);
    };
    for (const p of [owner, guest, other]) await p.setViewportSize({width: 1440, height: 920});
    await owner.goto('/calendar?date=2026-02-17');
    assert.match(await owner.innerText('.day-agenda'), /农历正月初一/);
    assert.match(await owner.innerText('.day-agenda'), /春节/);
    const pickGuest = async () => {
        await owner.click('#openPeople');
        await owner.getByRole('button', {name: '技术部', exact: true}).click();
        await owner.fill('#findPeople', '启航');
        await owner.locator('#peopleRows label').filter({hasText: '周启航'}).click();
        await owner.click('#applyPeople');
        assert.match(await owner.innerText('#chosenPeople'), /周启航/);
    };
    await owner.goto('/calendar?date=' + day);
    await owner.getByText('新建日程', {exact: true}).click();
    await owner.fill('#title', '整理资料与评审准备');
    await owner.locator('.switch-track').click();
    assert.doesNotMatch(await owner.innerText('#duration'), /4 位/);
    await pickGuest();
    await owner.click('#openPeople');
    await owner.locator('#peopleRows label').filter({hasText: '周启航'}).click();
    await owner.click('#cancelPeople');
    assert.match(await owner.innerText('#chosenPeople'), /周启航/);
    await submit(owner);
    const shared = new URL(owner.url()).pathname;
    assert.match(await owner.innerText('.entry-kicker'), /共享日程/);
    await guest.goto('/calendar/invitations');
    await guest.locator('.draft-link').filter({hasText: '整理资料与评审准备'}).first().click();
    await guest.click('#replyForm [value="ACCEPTED"]');
    await guest.locator('#myReply').filter({hasText: '已接受'}).waitFor();
    await other.goto('/calendar?date=' + day);
    assert.doesNotMatch(await other.innerText('main'), /整理资料与评审准备/);
    await owner.goto(shared + '/edit');
    await owner.click('#chosenPeople button');
    await submit(owner);
    assert.match(await owner.innerText('.entry-kicker'), /个人日程/);
    await guest.goto('/calendar?date=' + day);
    assert.doesNotMatch(await guest.innerText('main'), /整理资料与评审准备/);
    await owner.goto(slot);
    await pickGuest();
    await owner.fill('#title', title);
    await owner.fill('#notes', '确认首批设备到货时间和现场验收安排。');
    const room = owner.locator('#roomList button').first();
    await room.click();
    await owner.locator('#roomList button.chosen:enabled').waitFor();
    await approveRoom(owner, hr, async application => {
        await owner.click('#reservationCalendar');
        await owner.locator('.day-agenda a[href="' + application + '"]').filter({hasText: '审批中'}).waitFor();
        await guest.goto('/calendar/invitations');
        assert.ok(!(await guest.innerText('main')).includes(title));
        await other.goto(slot);
        await other.locator('#roomList button').first().filter({hasText: '已预订'}).waitFor();
    });
    const path = new URL(owner.url()).pathname;
    await guest.goto('/todos?kind=invitation&q=' + encodeURIComponent(title));
    await guest.click('.todo-quick summary');
    assert.match(await guest.innerText('.todo-quick-body'), /首批设备到货/);
    await guest.click('.todo-buttons button[value="ACCEPTED"]');
    await guest.locator('.flash-success').waitFor();
    assert.equal(await guest.locator('.todo-entry').count(), 0);
    await guest.goto(path);
    await guest.locator('#myReply').filter({hasText: '已接受'}).waitFor();
    await owner.goto(path);
    assert.match(await owner.innerText('.guest-row'), /已接受/);
    await other.goto(slot);
    await other.locator('#roomList button').first().filter({hasText: '已预订'}).waitFor();
    await guest.goto('/calendar?date=' + day);
    assert.match(await guest.innerText('.day-agenda'), /供应商交付计划评审/);
    await checkMeetingActions(owner, guest, other, path, day);
    await owner.goto(path + '/edit');
    const reminder = owner.locator('#scheduleHint');
    assert.ok(await reminder.isHidden());
    const originalTime = await owner.inputValue('#startTime');
    await owner.fill('#startTime', '09:15');
    assert.ok(await reminder.isVisible());
    await owner.fill('#startTime', originalTime);
    assert.ok(await reminder.isHidden());
    await owner.fill('#startTime', '0930');
    await approveRoom(owner, hr, async application => {
        // 改签 09:30–10:00 与原会重叠。组织者仍能打开原会、原样保存，审批单和回复不失效。
        await owner.goto(path + '/edit');
        await owner.locator('#roomList button.chosen:enabled').waitFor();
        assert.match(await owner.innerText('#pendingChange'), /改签审批中.*释放预留时段/);
        assert.equal(await owner.getAttribute('#pendingChange a', 'href'), application);
        assert.ok(await owner.locator('#roomId').evaluate(el =>
            el.validity.valid && !el.tomselect.options[el.value].disabled));
        const save = owner.locator('#eventForm button[type=submit]');
        await owner.fill('#startTime', '0915');
        assert.match(await owner.innerText('#pendingChange'), /先撤回/);
        assert.ok(await save.isDisabled());
        await owner.fill('#startTime', originalTime);
        await owner.locator('#roomList button.chosen:enabled').waitFor();
        assert.equal(await save.innerText(), '保存会议');
        await submit(owner);
        assert.equal(new URL(owner.url()).pathname, path);
        await guest.goto(path);
        assert.match(await guest.innerText('#myReply'), /已接受/);
    });
    assert.equal(new URL(owner.url()).pathname, path);
    await guest.goto(path);
    assert.match(await guest.innerText('#myReply'), /待回复/);
    await guest.click('#replyForm [value="DECLINED"]');
    await guest.locator('#myReply').filter({hasText: '已拒绝'}).waitFor();
    await owner.goto(path);
    await owner.click('#cancelEvent button');
    await owner.click('#confirmDialog button[value=confirm]');
    await owner.waitForURL('**/calendar?date=' + day);
    await other.goto(slot);
    await other.locator('#roomList button').first().filter({hasText: '空闲'}).waitFor();

    await owner.goto('/calendar/new?date=' + day);
    await owner.fill('#title', '整理季度预算');
    await owner.locator('.switch-track').click();
    await submit(owner);
    await owner.goto('/calendar?date=' + day);
    assert.match(await owner.innerText('.day-agenda'), /整理季度预算/);
    await other.goto('/calendar?date=' + day);
    assert.doesNotMatch(await other.innerText('main'), /整理季度预算/);
    await owner.goto('/contacts/new?group=upstream');
    const scopeHint = owner.locator('#contactVisibility');
    assert.ok(await scopeHint.isHidden());
    for (const [scope, label] of [['DEPARTMENT', '本部门'], ['COMPANY', '全公司'], ['PRIVATE', '']]) {
        await owner.locator('#visibility').evaluate((select, value) => select.tomselect.setValue(value), scope);
        assert.equal(await scopeHint.isVisible(), Boolean(label));
        if (label) assert.ok((await scopeHint.innerText()).includes(label));
    }
    await owner.fill('#name', '王宁');
    await owner.fill('#company', '远帆设备（示例）');
    await owner.fill('#email', 'sales@example.test');
    await owner.fill('#position', '客户经理');
    await owner.click('.partner-form button[type=submit]');
    await owner.locator('.partner-line').filter({hasText: '远帆'}).waitFor();
    await other.goto('/contacts?group=upstream');
    assert.doesNotMatch(await other.innerText('main'), /远帆/);
    await owner.locator('.partner-actions a').first().click();
    await owner.locator('#visibility').evaluate(s => s.tomselect.setValue('COMPANY'));
    await owner.click('.partner-form button[type=submit]');
    await owner.waitForURL('**/contacts?group=upstream');
    await other.reload();
    assert.match(await other.innerText('main'), /远帆/);
    assert.equal(await other.locator('.partner-actions').count(), 0);
    for (const url of ['/calendar/new', '/calendar/new?meeting=true', '/calendar?date=' + day, '/contacts', '/contacts?group=upstream']) {
        await other.setViewportSize({width: 375, height: 812});
        await other.goto(url);
        if (url.startsWith('/calendar/new')) {
            await other.click('#openPeople');
            assert.ok(await other.locator('#peopleDialog').evaluate(d => d.scrollWidth <= d.clientWidth));
            await other.locator('#peopleRows label').first().click();
            await other.click('#applyPeople');
            assert.equal(await other.locator('#chosenPeople button').count(), 1);
        }
        assert.ok(await other.evaluate(() => document.documentElement.scrollWidth <= innerWidth), url);
    }
    await owner.locator('.partner-actions button').first().click();
    await owner.click('#confirmDialog button[value=confirm]');
    await owner.locator('.flash-success').filter({hasText: '联系人已归档'}).waitFor();
    await owner.locator('.directory .segmented a').last().click();
    await owner.locator('.partner-actions button').filter({hasText: '恢复'}).first().click();
    await owner.locator('.flash-success').filter({hasText: '联系人已恢复'}).waitFor();
    await owner.locator('.partner-line').filter({hasText: '远帆'}).waitFor();
    await owner.goto(slot);
    await owner.fill('#title', '供应商验收联络');
    await owner.fill('#location', '3 号楼');
    await owner.fill('#notes', '内部采购意见，不进入邀请正文。');
    await submit(owner);
    await owner.click('#externalInvite summary');
    await owner.locator('#recipient').evaluate(s => s.tomselect.setValue(s.options[1].value));
    const mail = new URL(await owner.getAttribute('#emailDraft', 'href'));
    assert.equal(mail.protocol, 'mailto:');
    assert.equal(mail.pathname, 'sales@example.test');
    assert.match(mail.searchParams.get('body'), /3 号楼/);
    assert.doesNotMatch(mail.searchParams.get('body'), /内部采购|&#10;/);
    console.log('PASS 双历节日、日程隔离、邀请与改期、会议室占用释放、上下游通讯录、外部邀请草稿与移动端');
}

async function checkDailyWork(owner, manager, admin) {
    const key = '华东 A&B+C';
    const subject = key + ' 联调清单';
    const params = page => new URL(page.url()).searchParams;
    for (const p of [owner, manager, admin]) await p.setViewportSize({width: 1440, height: 920});

    await owner.goto('/dashboard');
    const day = owner.locator('.week-strip a').nth(2);
    const date = await day.getAttribute('data-date');
    await day.click();
    assert.equal(await day.getAttribute('aria-current'), 'date');
    assert.equal(await owner.locator('.agenda-actions a').count(), 3);
    assert.ok(await owner.locator('.agenda-actions a').evaluateAll((links, day) =>
        links.every(a => new URL(a.href).searchParams.get('date') === day), date));
    await owner.locator('.agenda-actions a[href^="/tasks/new"]').click();
    assert.equal((await owner.inputValue('#dueDate')).replace(/\D/g, ''), date.replaceAll('-', ''));
    await owner.fill('#title', subject);
    await owner.locator('#assigneeId').evaluate(el => el.tomselect.setValue(
        Array.from(el.options).find(o => o.textContent.includes('周启航')).value));
    await owner.click('.work-editor button[type=submit]');
    await owner.waitForURL(/\/tasks\/\d+$/);

    await owner.goto('/tasks?scope=created&state=open&due=week&keyword=' + encodeURIComponent(key));
    await owner.locator('a.work-row').filter({hasText: subject}).click();
    await owner.click('[data-task-dialog="taskEditor"]');
    const transferHint = owner.locator('#transferHint');
    assert.ok(await transferHint.isHidden());
    const assignee = owner.locator('#taskEditor #assigneeId');
    const originalAssignee = await assignee.inputValue();
    await assignee.evaluate(el => el.tomselect.setValue([...el.options].find(o => o.value && o.value !== el.value).value));
    assert.ok(await transferHint.isVisible());
    await assignee.evaluate((el, previous) => el.tomselect.setValue(previous), originalAssignee);
    assert.ok(await transferHint.isHidden());
    await owner.fill('#details', '请确认联调时间，补齐验收文档。');
    await owner.click('button[value=update]');
    await owner.locator('.work-text').filter({hasText: '补齐验收文档'}).waitFor();
    await owner.click('.back-link');
    await owner.waitForURL(url => url.pathname === '/tasks');
    assert.equal(params(owner).get('due'), 'week');
    assert.equal(params(owner).get('keyword'), key);
    assert.equal(await owner.locator('a.work-row').count(), 1);

    await manager.goto('/dashboard');
    await manager.locator('.week-strip a').nth(2).click();
    await manager.click('.desk-filters a[data-kind=task]');
    await manager.locator('.awaiting[data-kind=task] .pending-row').filter({hasText: subject}).waitFor();
    assert.equal(params(manager).get('queueKind'), 'task');
    assert.equal(await manager.locator('.week-strip [aria-current]').getAttribute('data-date'), date);
    await manager.locator('[data-week]:visible').click();
    assert.equal(await manager.locator('.week-strip [aria-current]').count(), 0);

    // 周末、月底或年末创建的任务可能跨月，在目标月份内检验切换。
    await manager.setViewportSize({width: 375, height: 812});
    const other = date.slice(0, 8) + (date.endsWith('01') ? '02' : '01');
    await manager.goto('/calendar?date=' + other);
    const scheduled = manager.locator('.day[data-date="' + date + '"]');
    const cells = await manager.locator('.month .day').evaluateAll(days =>
        days.map(day => ({ width: day.offsetWidth, height: day.offsetHeight })));
    assert.equal(new Set(cells.map(cell => cell.height)).size, 1, '日程标记不能撑高所在周');
    assert.ok(cells.every(cell => cell.height >= 44 && cell.height <= cell.width * 1.25),
        '手机月历应保留点按空间，避免日期格过长');
    assert.notEqual(await scheduled.locator('.task').first().evaluate(el => getComputedStyle(el).backgroundColor),
        'rgba(0, 0, 0, 0)');
    await scheduled.click();
    await manager.waitForURL(url => url.searchParams.get('date') === date);
    assert.equal(await scheduled.getAttribute('aria-current'), 'date');
    assert.match(await manager.innerText('.day-agenda'), /联调清单/);
    assert.ok((await manager.getAttribute('.calendar-head .btn-primary', 'href')).includes(date));
    await manager.goto('/notifications?state=unread&type=SYSTEM&keyword=' + encodeURIComponent(key));
    await manager.check('#selectUnread');
    assert.equal(await manager.locator('.mail-select input:checked').count(), 2);
    await manager.click('#mailBatch button');
    await manager.locator('.flash-success').waitFor();
    assert.equal(params(manager).get('keyword'), key);
    assert.equal(await manager.locator('.notification-item').count(), 0);

    await manager.click('.mobile-dock a[href="/todos"]');
    await manager.fill('.todo-query input', key);
    await manager.press('.todo-query input', 'Enter');
    await manager.waitForURL(url => url.searchParams.get('q') === key);
    await manager.locator('.todo-summary').waitFor();
    await manager.locator('#todoSort').evaluate(el => el.tomselect.setValue('desc'));
    await manager.waitForURL(url => url.searchParams.get('sort') === 'desc');
    await manager.click('.todo-quick summary');
    assert.match(await manager.innerText('.todo-quick-body'), /补齐验收文档/);
    await manager.click('.todo-buttons button[value=complete]');
    await manager.click('#confirmDialog button[value=confirm]');
    await manager.locator('.flash-success').waitFor();
    assert.equal(params(manager).get('q'), key);
    assert.equal(params(manager).get('sort'), 'desc');
    assert.equal(await manager.locator('.todo-entry').count(), 0);
    for (const url of ['/calendar', '/chat', '/apps', '/dashboard']) {
        await manager.click('.mobile-dock a[href="' + url + '"]');
        await manager.waitForURL(next => next.pathname === url);
        assert.equal(await manager.getAttribute('.mobile-dock [aria-current]', 'href'), url);
        assert.ok(await manager.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    }
    await manager.setViewportSize({width: 1440, height: 920});

    await admin.goto('/applications?scope=all');
    await admin.click('.period-options button[value=week]');
    await admin.waitForURL(url => url.searchParams.get('period') === 'week');
    const start = await admin.inputValue('#from');
    assert.ok(start && await admin.inputValue('#to'));
    await admin.locator('.record-link a').first().click();
    await admin.click('.back-link');
    assert.equal(await admin.inputValue('#from'), start);
    assert.equal(params(admin).get('scope'), 'all');
    console.log('PASS 日程选日、跨端任务与待办、筛选返回、消息批量已读、手机导航');
}

async function checkEmployeeIsolation(browser, admin) {
    const other = await login(browser, 'admin2', 'admin123');
    const save = '.form-main button[type=submit]';
    const open = async page => {
        await page.goto('/employees?keyword=finance2');
        await page.locator('tbody tr').filter({hasText: '@finance2'}).locator('a[href*="/edit"]').click();
        await page.waitForURL(url => /^\/employees\/\d+\/edit$/.test(url.pathname));
    };
    const assign = async value => {
        await open(admin);
        await admin.getByRole('link', {name: '任职与权限'}).click();
        await admin.locator('select#role').evaluate((field, value) => field.tomselect.setValue(value), value);
        await admin.click(save);
        await admin.locator('.flash-success').waitFor();
    };
    try {
        await other.setViewportSize({width: 390, height: 844});
        await open(other);
        assert.equal(await other.locator('main [name=role],main [name=password],main [name=enabled]').count(), 0);
        assert.ok(await other.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
        const phone = await other.inputValue('#phone');
        await other.fill('#phone', '13900001111');
        await assign('EMPLOYEE');
        await other.click(save);
        await other.locator('main [role=alert]').filter({hasText: '本次修改未保存'}).waitFor();
        assert.equal(await other.inputValue('#phone'), '13900001111');
        assert.match(await other.innerText('main .page-subtitle'), /普通员工/);
        await other.click(save);
        await other.locator('.flash-success').waitFor();
        await open(other);
        assert.match(await other.innerText('main .page-subtitle'), /普通员工/);
        assert.equal(await other.inputValue('#phone'), '13900001111');
        await other.fill('#phone', phone);
        await other.click(save);
        await other.locator('.flash-success').waitFor();
        await assign('FINANCE');
        console.log('PASS 员工档案分离、手机端过期表单保留输入、二次核对不恢复已撤销角色');
    } finally {
        await other.context().close();
    }
}

async function checkOrganization(admin, owner, manager, hr) {
    const pick = (selector, text) => admin.locator(selector).evaluate((field, text) => {
        const option = [...field.options].find(o => o.text.includes(text));
        if (!option || !option.value) throw new Error('缺少选项 ' + text);
        field.tomselect.setValue(option.value);
    }, text);
    for (const url of ['/roles', '/departments', '/delegations']) {
        await admin.setViewportSize({width: 375, height: 812});
        await admin.goto(url);
        assert.equal(await admin.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true);
    }
    await admin.setViewportSize({width: 1440, height: 900});
    await admin.goto('/roles');
    await admin.locator('.role-row').filter({hasText: '财务专员'}).click();
    assert.equal(await admin.inputValue('#role'), 'FINANCE');
    await admin.goto('/departments');
    const team = admin.locator('.org-unit').filter({hasText: '技术部'}).first();
    await team.getByText('新增下级').click();
    assert.ok(await admin.inputValue('#parentId'));
    assert.doesNotMatch(await admin.innerText('main'), /删除前请先/);
    await admin.fill('#name', '平台工程组');
    await admin.fill('#code', 'PLATFORM');
    await admin.click('.form-main button[type=submit]');
    const child = admin.locator('.org-unit').filter({hasText: '平台工程组'});
    await child.waitFor();
    await admin.click('.org-toggle-all');
    assert.equal(await child.isVisible(), false);
    await admin.click('.org-toggle-all');
    await child.waitFor();
    await admin.goto('/delegations');
    await pick('#pair', '技术部');
    await admin.fill('#reason', '负责人异地培训');
    await admin.click('form[action="/delegations"] button[type=submit]');
    await admin.locator('.delegation-row').filter({hasText: '生效中'}).waitFor();
    await admin.click('.delegation-row button');
    await admin.click('#confirmDialog button[value=confirm]');
    await admin.locator('.delegation-row').filter({hasText: '已撤销'}).waitFor();

    await owner.setViewportSize({width: 1440, height: 900});
    await owner.goto('/calendar/new?meeting=true&date=' + (new Date().getFullYear() + 2) + '-08-10');
    await owner.fill('#title', '交接场景会议');
    await owner.locator('#roomList button:enabled').first().click();
    await owner.locator('#roomList button.chosen:enabled').waitFor();
    await approveRoom(owner, hr);
    const path = new URL(owner.url()).pathname;
    await admin.goto('/employees?keyword=张伟');
    await admin.click('a[data-action="停用账号"]');
    await admin.locator('#calendarAction').waitFor({state: 'attached'});
    assert.doesNotMatch(await admin.innerText('main'), /交接场景会议/);
    await pick('#calendarAction', '转交给同事');
    await pick('#successorId', '周启航');
    await admin.click('.form-main button[type=submit]');
    await admin.click('#confirmDialog button[value=confirm]');
    await admin.locator('.flash-success').waitFor();
    await manager.goto(path);
    await manager.getByText('编辑会议', {exact: true}).waitFor();
    await owner.goto('/dashboard');
    assert.equal(new URL(owner.url()).pathname, '/login');
    console.log('PASS 角色筛选、组织树、限时代理、停用交接及会话失效');
}

async function checkPasswordFeedback(page) {
    const original = page.url();
    await page.goto('/profile');
    const sample = 'Example-42';
    const warning = '新密码不能与原密码相同';
    const group = page.locator('.form-field:has(#newPassword)');
    const error = group.locator('.field-error').filter({hasText: warning});
    const initial = await page.innerText('.profile-form');
    assert.doesNotMatch(initial, /BCrypt|避免跨网站复用|请勿将账号借给/i);
    assert.doesNotMatch(initial, /演示账号|所有设备需重新登录|当前密码|本地密码/);
    assert.equal(await page.innerText('.profile-form h2'), '修改密码');
    assert.match(await page.innerText('label[for="currentPassword"]'), /^原密码/);
    assert.equal(await page.getAttribute('#currentPassword', 'placeholder'), '请输入原密码');
    assert.match(await page.getAttribute('#newPassword', 'placeholder'), /6-64/);
    assert.ok(!initial.includes(warning));
    await page.fill('#currentPassword', sample);
    assert.ok(await error.isHidden());
    await page.fill('#newPassword', sample);
    assert.ok(await error.isVisible());
    await page.fill('#currentPassword', sample + 'x');
    assert.ok(await error.isHidden());
    await page.fill('#currentPassword', sample);
    assert.ok(await error.isVisible());
    await page.fill('#newPassword', sample + 'x');
    assert.ok(await error.isHidden());
    await page.fill('#newPassword', sample);
    await page.fill('#confirmPassword', sample);
    await page.click('.profile-form button[type=submit]');
    assert.equal(new URL(page.url()).pathname, '/profile');
    await page.locator('#newPassword:focus').waitFor();
    assert.ok(await error.isVisible());
    await page.goto(original);
}

async function checkWorkspaceNavigation(owner, admin, finance) {
    const workspace = owner.getByRole('navigation', {name: '工作空间', exact: true});
    const groups = {
        '日常办公': ['/dashboard', '/todos', '/tasks', '/apps'],
        '日程与沟通': ['/calendar', '/chat', '/mail', '/contacts'],
        '审批与办理': ['/applications', '/approvals', '/copies']
    };
    assert.deepEqual(await workspace.locator('.nav-section').allInnerTexts(), Object.keys(groups));
    for (const [name, paths] of Object.entries(groups)) {
        const links = workspace.getByRole('group', {name, exact: true}).getByRole('link');
        assert.deepEqual(await links.evaluateAll(items => items.map(a => a.getAttribute('href'))), paths, name);
    }

    const payments = finance.getByRole('group', {name: '审批与办理'}).getByRole('link', {name: '付款台账'});
    assert.equal(await payments.getAttribute('href'), '/payments');
    for (const page of [admin, finance]) {
        const original = page.viewportSize();
        await page.setViewportSize({width: 1280, height: 720});
        assert.ok(await page.locator('.workspace-nav').evaluate(nav => nav.scrollHeight <= nav.clientHeight));
        await page.setViewportSize(original);
    }

    const desktop = finance.viewportSize();
    await finance.setViewportSize({width: 360, height: 640});
    await finance.goto('/payments');
    await finance.click('#menuToggle');
    assert.ok(await payments.evaluate(link => {
        const item = link.getBoundingClientRect();
        const nav = link.closest('nav').getBoundingClientRect();
        return link === document.activeElement && item.top >= nav.top && item.bottom <= nav.bottom;
    }));
    await finance.keyboard.press('Escape');
    await finance.setViewportSize(desktop);
    await finance.goto('/dashboard');

    const approvalShortcut = '.topbar a[href="/approvals"]';
    assert.ok(await owner.isVisible('.sidebar a[href="/approvals"]'));
    assert.ok(await owner.isHidden(approvalShortcut));
    await owner.click('#menuToggle');
    assert.ok(await owner.isVisible(approvalShortcut));
    await owner.click('#menuToggle');
    await owner.click('.sidebar a[href="/apps"]');
    await owner.fill('#filterApps', '预订会议');
    assert.equal(await owner.locator('.app-item:visible').count(), 1);
    await owner.click('.app-item:visible .favorite-toggle');
    await owner.locator('.pinned-list a').filter({hasText: '预订会议'}).waitFor();
    await owner.click('.sidebar a[href="/dashboard"]');
    await owner.waitForURL('**/dashboard');
    assert.deepEqual(await owner.locator('.desk-shortcuts a').allTextContents().then(a => a.map(s => s.trim())), ['预订会议']);
    await owner.click('.desk-apps .panel-link');
    await owner.click('.favorite-toggle[aria-pressed=true]');
    await owner.locator('.app-favorites p').waitFor();
    await owner.keyboard.press('Control+k');
    await owner.keyboard.type('OA');
    await owner.keyboard.press('Enter');
    await owner.waitForURL(/\/search\?q=OA/);
    await owner.setViewportSize({width: 375, height: 812});
    assert.ok(await owner.isVisible(approvalShortcut));
    await owner.fill('#searchTerm', '请假申请');
    await owner.press('#searchTerm', 'Enter');
    await owner.locator('main a[href="/applications/new/leave"]').waitFor();
    for (const url of ['/todos', '/apps', '/search?q=请假申请']) {
        await owner.goto(url);
        assert.equal(await owner.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true);
    }
    await owner.setViewportSize({width: 1440, height: 900});
    await admin.click('.manage-link');
    await admin.locator('.org-overview').waitFor();
    assert.ok(await admin.isVisible(approvalShortcut));
    await admin.click('.return-work');
    await admin.locator('.awaiting').waitFor();
}

async function check(browser) {
    const [owner, manager, finance, admin] = await Promise.all([
        login(browser, 'zhangwei', '123456'), login(browser, 'manager', 'manager123'),
        login(browser, 'finance', 'finance123'), login(browser, 'admin', 'admin123')
    ]);
    assert.equal(await owner.locator('.scope').innerText(), '仅本人');
    assert.equal(await manager.locator('.scope').innerText(), '仅本人');
    assert.equal(await finance.locator('.scope').innerText(), '全公司');
    assert.equal(await finance.locator('a[href="/employees"]').count(), 0);
    await checkPasswordFeedback(owner);
    await checkWorkspaceNavigation(owner, admin, finance);
    const count = kind => manager.locator('[data-' + kind + '-count]').first().innerText().then(Number);
    const before = { unread: await count('unread'), pending: await count('pending') };
    const path = await submit(owner, title);
    await manager.bringToFront();
    const poll = manager.waitForResponse(r => ['/dashboard/queue', '/dashboard'].includes(new URL(r.url()).pathname) && r.request().headers()['x-flow-refresh'] === '1' && r.status() === 200, {timeout: 40000});

    await admin.goto('/departments');
    await admin.locator('.org-actions a[href$="/edit"]').first().click();
    await admin.locator('#delegateId').waitFor({state: 'attached'});
    assert.ok(await admin.locator('#delegateId').count());
    await admin.goto('/workflow');
    await admin.goto('/admin/cache');
    assert.doesNotMatch(await admin.innerText('main'), /回填缓存|缓存键统一使用/);
    await admin.goto('/employees/new');
    assert.doesNotMatch(await admin.innerText('main'), /停用前|交接方式/);
    await admin.goto('/employees');
    await owner.setViewportSize({width: 375, height: 812});
    for (const [slug, end, limit] of [['leave', '20280101', 365], ['trip', '20270630', 180]]) {
        await owner.goto('/applications/new/' + slug);
        await owner.locator('#startDate').pressSequentially('20270101');
        await owner.locator('#endDate').pressSequentially(end);
        await owner.locator('#endDate').press('Tab');
        assert.equal(await owner.$eval('#endDate', e => e.validity.valid), false);
        assert.match(await owner.locator('.request-period .field-error:visible').innerText(), new RegExp(limit + ' 天'));
        assert.equal(await owner.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true);
    }
    assert.equal((await poll).status(), 200);
    await manager.locator('.pending-row').filter({hasText: title}).waitFor();
    assert.equal(await count('unread'), before.unread + 1);
    assert.equal(await count('pending'), before.pending + 1);
    await approve(manager, path);
    await approve(finance, path);
    await owner.goto(path);
    assert.match(await owner.locator('main').innerText(), /已通过/);

    await finance.goto('/dashboard');
    await manager.goto('/dashboard');
    assert.match(await finance.locator('.figures').innerText(), /35\.60/);
    assert.doesNotMatch(await manager.locator('.chart-foot').innerText(), /35\.60/);

    const withdrawn = title + ' 撤回';
    const other = await submit(owner, withdrawn);
    assert.notEqual(path, other);
    await owner.click('.withdraw-box button');
    await owner.click('#confirmDialog button[value=confirm]');
    await owner.locator('.flash-success').filter({hasText: '申请已撤回'}).waitFor();
    await manager.goto('/notifications');
    const closed = manager.locator('.notification-item').filter({hasText: withdrawn});
    assert.match(await closed.innerText(), /已撤回/);
    assert.equal(await closed.locator('a, .unread-dot').count(), 0);
    // 在两次轮询间撤回 A 并新增 B，总数相同也要替换工作台列表。
    const oldTitle = title + ' 旧任务';
    const newTitle = title + ' 新任务';
    await submit(owner, oldTitle);
    await manager.goto('/dashboard');
    await manager.locator('.pending-row').filter({hasText: oldTitle}).waitFor();
    const sameCount = await count('pending');
    await owner.click('.withdraw-box button');
    await owner.click('#confirmDialog button[value=confirm]');
    await owner.locator('.flash-success').filter({hasText: '申请已撤回'}).waitFor();
    await submit(owner, newTitle);
    await manager.bringToFront();
    await manager.evaluate(() => document.dispatchEvent(new Event('visibilitychange')));
    await manager.locator('.pending-row').filter({hasText: newTitle}).waitFor();
    assert.equal(await manager.locator('.pending-row').filter({hasText: oldTitle}).count(), 0);
    assert.equal(await count('pending'), sameCount);
    await checkWorkspace(owner, manager, finance);
    await checkEmployeeIsolation(browser, admin);
    await checkCollaboration(browser, owner, manager, finance, admin);
    await checkChat(owner, manager, finance);
    const hr = await login(browser, 'hr', 'hr123');
    await checkPlanner(owner, manager, finance, hr);
    await checkBulletin(admin, owner);
    await checkDailyWork(owner, manager, admin);
    await checkOrganization(admin, owner, manager, hr);
    assert.deepEqual(errors, []);
    console.log('PASS 角色汇总、日期边界、角标与列表轮询、经理及财务审批、撤回提醒');
}

(async () => {
    const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || undefined,
        channel: process.env.CHROME_PATH ? undefined : 'chrome', headless: true });
    try { await check(browser); } finally { await browser.close(); }
})().catch(error => { console.error(error, errors); process.exitCode = 1; });
