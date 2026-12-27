// 仅在本机一次性演示库运行，会创建任务、制度、会议室和测试预订。
const assert = require('node:assert/strict');
const {chromium} = require('playwright-core');
const baseURL = process.env.OA_E2E_URL || '';
assert.match(baseURL, /^http:\/\/127\.0\.0\.1:\d+$/);
assert.notEqual(new URL(baseURL).port, '8090');
const desktop = {width: 1440, height: 900};
const mobile = {width: 375, height: 812};
const confirm = '#confirmDialog button[value=confirm]';
const token = Date.now().toString(36);
const approveRoom = require('./room-approval.cjs');
const errors = [];
const day = (new Date().getFullYear() + 1) + '-08-16';

async function login(browser, username, password) {
    const context = await browser.newContext({baseURL, viewport: desktop});
    const page = await context.newPage();
    page.setDefaultTimeout(7500);
    page.on('pageerror', e => errors.push(e.message));
    page.on('response', r => {
        if (r.status() >= 500) errors.push(r.status() + ' ' + r.url());
    });
    await page.goto('/login');
    await page.fill('#username', username);
    await page.fill('#password', password);
    await page.click('.login-submit');
    await page.waitForURL('**/dashboard');
    return page;
}

async function layouts(page, label) {
    const original = page.viewportSize();
    for (const size of [desktop, mobile, {width: 320, height: 700}]) {
        await page.setViewportSize(size);
        const overflow = await page.evaluate(async () => {
            await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
            const widths = [document.documentElement.scrollWidth - innerWidth];
            for (const node of document.querySelectorAll('dialog[open],.day-agenda,.month,.work-detail,#roomEditor')) {
                widths.push(node.scrollWidth - node.clientWidth);
            }
            return Math.max(...widths);
        });
        if (overflow > 1) errors.push(label + ' ' + size.width + 'px 横向溢出 ' + overflow + 'px');
    }
    await page.setViewportSize(original);
}

async function select(page, selector, text) {
    await page.locator(selector).evaluate((field, text) => {
        const opt = [...field.options].find(o => o.value === text || o.text.includes(text));
        if (!opt) throw new Error('未找到 ' + text);
        if (field.tomselect) field.tomselect.setValue(opt.value);
        else {
            field.value = opt.value;
            field.dispatchEvent(new Event('change', {bubbles: true}));
        }
    }, text);
}

async function work(owner, manager) {
    const title = '阶段复核 ' + token;
    const note = '已核对清单\n请补齐 & 复查 <第二项> ' + token;
    const box = 'textarea[name=note]';
    await owner.goto('/tasks/new?date=' + day);
    await owner.fill('#title', title);
    await owner.fill('#dueDate', '2000-01-01');
    assert.match(await owner.locator('#dueTime').evaluate(el => el.validationMessage), /截止时间须晚于/);
    await owner.fill('#dueDate', day);
    assert.ok(await owner.locator('#dueTime').evaluate(el => el.validity.valid));
    await select(owner, '#assigneeId', '周启航');
    await owner.click('.work-editor button[type=submit]');
    await owner.waitForURL(/\/tasks\/\d+$/);
    const path = new URL(owner.url()).pathname;
    await manager.goto(path);
    await owner.setViewportSize(mobile);
    await owner.fill(box, note);
    await manager.click('button[value=start]');
    await manager.locator('.work-state[data-state=DOING]').waitFor();
    await owner.click('button[value=comment]');
    await owner.locator('#progressError').waitFor();
    assert.equal(await owner.inputValue(box), note);
    assert.equal(await owner.getAttribute(box, 'aria-describedby'), 'progressError');
    assert.ok(await owner.locator(box + ':focus').count());
    assert.equal(await owner.locator('.work-history article').filter({hasText: token}).count(), 0);
    await layouts(owner, '任务冲突');
    await owner.click('button[value=comment]');
    const saved = owner.locator('.work-history article').filter({hasText: token});
    await saved.waitFor();
    assert.equal(await saved.count(), 1);

    await manager.reload();
    await owner.fill(box, '办结前的文字');
    await manager.click('button[value=complete]');
    await manager.locator('.work-state[data-state=DONE]').waitFor();
    await owner.click('button[value=comment]');
    await owner.locator('textarea[name=note][readonly]').waitFor();
    assert.equal(await owner.inputValue(box), '办结前的文字');
    assert.ok(await owner.locator(box).evaluate(node => node.readOnly));
    assert.equal(await owner.locator('button[value=comment]').count(), 0);
    await owner.click('button[value=reopen]');
    await owner.locator('button[value=update]').waitFor({state: 'attached'});
    await manager.reload();
    await manager.fill(box, '旧负责人未发送的文字');
    await owner.click('[data-task-dialog="taskEditor"]');
    await select(owner, '#taskEditor #assigneeId', '王芳');
    await owner.click('button[value=update]');
    await owner.locator('.work-meta').filter({hasText: '王芳'}).waitFor();
    await manager.click('button[value=comment]');
    await manager.locator('.work-detail').waitFor({state: 'detached'});
    assert.equal(await manager.locator('.work-detail').count(), 0);
    assert.equal(await owner.locator('.work-history article').filter({hasText: '旧负责人'}).count(), 0);
    await owner.click('button[value=cancel]');
    await owner.click(confirm);
    await owner.locator('.work-state[data-state=CANCELLED]').waitFor();
    console.log('PASS 任务冲突回填与焦点、重试只写一次、办结后只读、转交后旧负责人不可见');
}

const article = (page, title) => page.locator('.notification-title a[data-notice]').filter({hasText: title});

async function filter(page, scope, state, title) {
    if (scope) await select(page, '.mail-filters select[name=kind]', 'POLICY');
    await select(page, '.mail-filters select[name=state]', state);
    await page.fill('.mail-filters input[type=search]', title);
    await page.click('.mail-filters button[type=submit]');
    await page.waitForURL(url => url.searchParams.get('state') === state && url.searchParams.get('keyword') === title);
    const params = new URL(page.url()).searchParams;
    assert.equal(params.get('scope'), scope);
    assert.equal(params.get('state'), state);
    assert.equal(params.get('keyword'), title);
    if (scope) assert.equal(params.get('kind'), 'POLICY');
    const tab = await page.innerText('.mail-tabs [aria-current=page]');
    assert.equal(tab, scope === 'sent' ? '我发布的' : scope === 'received' ? '公告与制度' : '业务通知');
}

async function closeReader(page) {
    const url = page.url();
    const topbar = await page.locator('.topbar').elementHandle();
    const reader = await page.locator('#noticeReader[open]').elementHandle();
    await page.keyboard.press('Escape');
    await page.waitForFunction(node => !node.isConnected, reader);
    assert.ok(await topbar.evaluate(node => node.isConnected), '关闭原文不应重载页面');
    assert.equal(page.url(), url);
}

async function notices(owner, hr) {
    const title = '会议室预订制度 ' + token;
    await hr.goto('/bulletins/new');
    await hr.check('[name=kind][value=POLICY]');
    await hr.fill('#title', title);
    await hr.fill('#content', '请在会议取消后释放预订，并按实际参会人数选择会议室。');
    await hr.check('[name=scope][value=all]');
    await hr.click('.bulletin-settings .switch-track');
    await hr.click('#bulletinForm button[type=submit]');
    await hr.click(confirm);
    await hr.waitForURL('**/notifications?scope=sent');
    await filter(hr, 'sent', 'active', title);
    await article(hr, title).waitFor();
    await layouts(hr, '已发布制度');

    await owner.goto('/notifications');
    await filter(owner, null, 'unread', title);
    await owner.locator('.notification-item').filter({hasText: title}).locator('[form=mailSingle]').click();
    await owner.locator('.empty-state').waitFor();
    await filter(owner, null, 'read', title);
    await article(owner, title).waitFor();
    await owner.getByRole('link', {name: '公告与制度', exact: true}).click();
    await owner.waitForURL('**/notifications?scope=received');
    await filter(owner, 'received', 'unread', title);
    await article(owner, title).waitFor();
    await layouts(owner, '公告未读原文');
    await article(owner, title).click();
    await owner.locator('#noticeReader[open] #sign button').waitFor();
    await layouts(owner, '制度签收抽屉');
    await closeReader(owner);
    assert.equal(await article(owner, title).count(), 0);
    await filter(owner, 'received', 'pending', title);
    await article(owner, title).click();
    await owner.click('#noticeReader #sign button');
    await owner.click(confirm);
    await owner.locator('#noticeReader .bulletin-receipt strong').filter({hasText: '已签收'}).waitFor();
    await closeReader(owner);
    assert.equal(await article(owner, title).count(), 0);
    await filter(owner, 'received', 'signed', title);
    await article(owner, title).waitFor();
    await article(hr, title).click();
    await hr.locator('details:has(#reason) summary').click();
    await hr.fill('#reason', '演示验证结束');
    await hr.click('form:has(#reason) button[type=submit]');
    await hr.click(confirm);
    await hr.locator('#noticeReader .reader-status.done').filter({hasText: '已撤回'}).waitFor();
    await closeReader(hr);
    await filter(hr, 'sent', 'withdrawn', title);
    await article(hr, title).waitFor();
    console.log('PASS 业务已读独立于原文阅读，签收、发布、撤回及关闭抽屉后保留筛选范围');
}

async function month(page) {
    await page.setViewportSize(mobile);
    await page.goto('/calendar?date=2028-01-05');
    await layouts(page, '月历');
    const dateCell = d => page.locator('.month .day[data-date="' + d + '"]');
    const selected = async d => {
        await page.locator('.day-agenda[data-date="' + d + '"]').waitFor();
        assert.equal(await page.getAttribute('.day[aria-current=date]', 'data-date'), d);
        assert.equal(new URL(page.url()).searchParams.get('date'), d);
        assert.ok(await page.locator('.calendar-head .page-actions a[href*="date="],.day-agenda .page-actions a').evaluateAll(
            (links, d) => links.length === 5 && links.every(a => new URL(a.href).searchParams.get('date') === d), d));
    };
    const response = page.waitForResponse(r => new URL(r.url()).pathname === '/calendar/day');
    const monthPane = await page.locator('.month').elementHandle();
    await dateCell('2028-01-11').click();
    await selected('2028-01-11');
    const content = await (await response).text();
    assert.match(content, /class="panel day-agenda"/);
    assert.doesNotMatch(content, /class="panel month"|id="sidebar"|<html/);
    // 延后首个真实请求，确认后一次点击能取消它，避免竞态只在快机器上偶现。
    let release;
    const hold = new Promise(resolve => { release = resolve; });
    const slow = '**/calendar/day?date=2028-01-16';
    await page.route(slow, async route => {
        await hold;
        // 浏览器 abort() 已先行取消请求时，Playwright 会报告路由已处理。
        await route.continue().catch(e => {
            if (!e.message.includes('Route is already handled')) errors.push(e.message);
        });
    });
    try {
        const sent = page.waitForRequest(slow);
        await dateCell('2028-01-16').click();
        await sent;
        await page.locator('.month-layout[aria-busy=true]').waitFor();
        assert.ok(await page.locator('.calendar-head').evaluate(node => node.inert));
        await dateCell('2028-01-31').click();
        await selected('2028-01-31');
    } finally {
        release();
        await page.unroute(slow);
    }
    assert.ok(await monthPane.evaluate(node => node.isConnected));
    assert.equal(await page.locator('.month-layout[aria-busy=true]').count(), 0);
    assert.equal(await page.locator('.calendar-head[inert], .day-agenda[inert]').count(), 0);
    await page.click('.month-nav [aria-label="下个月"]');
    await selected('2028-02-29');
    await page.click('.month-switch summary');
    await page.click('.month-options [aria-label="下一年"]');
    await selected('2029-02-28');
    await page.setViewportSize(desktop);
    await page.goto('/calendar?date=2026-02-16');
    await dateCell('2026-02-17').click();
    await selected('2026-02-17');
    assert.match(await page.innerText('.day-agenda'), /农历正月初一/);
    assert.match(await page.innerText('.day-agenda'), /春节/);
    console.log('PASS 日历局部加载、快速选日、闰年月末、跳年及农历节日');
}

async function guests(owner) {
    assert.equal(await owner.locator('#guestIds option').count(), 0);
    await owner.click('#openPeople');
    await owner.locator('#peopleRows label').first().waitFor();
    await layouts(owner, '通讯录选人');
    for (const [dept, term, name] of [['技术部', '启航', '周启航'], ['产品部', '王芳', '王芳']]) {
        await owner.getByRole('button', {name: dept, exact: true}).click();
        const search = owner.waitForResponse(r => {
            const url = new URL(r.url());
            return url.pathname === '/api/people' && url.searchParams.get('q') === term && url.searchParams.has('dept');
        });
        await owner.fill('#findPeople', term);
        const result = await (await search).json();
        assert.ok(result.items.length > 0 && result.items.length <= 25);
        assert.ok(result.items.every(p => p.unit === dept && !('email' in p) && p.id !== result.actor));
        await owner.locator('#peopleRows label').filter({hasText: name}).click();
    }
    await owner.click('#onlySelected');
    assert.equal(await owner.locator('#peopleRows input:checked').count(), 2);
    await owner.fill('#findPeople', '王芳');
    await owner.locator('#peopleRows input:checked').waitFor();
    assert.equal(await owner.locator('#peopleRows label').count(), 1);
    const byEmail = owner.waitForResponse(r => {
        const url = new URL(r.url());
        return url.pathname === '/api/people' && url.searchParams.has('include') && url.searchParams.get('q') === '@';
    });
    await owner.fill('#findPeople', '@');
    const selected = await (await byEmail).json();
    assert.equal(selected.items.length, 2);
    assert.ok(selected.items.every(p => !('email' in p)));
    await owner.locator('#peopleRows input:checked').nth(1).waitFor();
    await owner.click('#applyPeople');
    assert.equal(await owner.locator('#chosenPeople button').count(), 2);
    assert.match(await owner.innerText('#slotSummary'), /共 3 人/);
    await owner.click('#openPeople');
    await owner.click('#onlySelected');
    await owner.locator('#peopleRows label').first().click();
    await owner.click('#cancelPeople');
    assert.equal(await owner.locator('#chosenPeople button').count(), 2);
}

async function validateForms(owner) {
    const valid = selector => owner.locator(selector).evaluate(el => el.validity.valid);
    await owner.goto('/contacts/new?group=upstream');
    for (const [field, value] of [['#direction', 'downstream'], ['#visibility', 'COMPANY']]) {
        await select(owner, field, value);
        assert.ok(await owner.locator(field).evaluate(el => el.required && !el.tomselect.options['']));
    }
    assert.ok(!await valid('#phone'));
    await owner.fill('#email', 'test@example.org');
    assert.ok(await valid('#phone'));
    await owner.fill('#phone', '123abc');
    assert.ok(!await valid('#phone'));
    await owner.fill('#phone', '+86 123-456');
    await owner.fill('#email', 'user@test');
    assert.ok(!await valid('#email'));
    await owner.fill('#email', '');
    assert.ok(await valid('#phone') && await valid('#email'));

    await owner.goto('/calendar/new?date=2000-01-01');
    assert.ok(await valid('#endTime'), '允许补记个人日程');
    await owner.click('#openPeople');
    await owner.locator('#peopleRows label').first().click();
    await owner.click('#applyPeople');
    assert.ok(!await valid('#endTime'));
    await owner.locator('.switch-track').click();
    assert.ok(!await valid('#endDate'));
    await owner.click('#chosenPeople button');
    assert.ok(await valid('#endDate'));

    await owner.goto('/calendar/new?meeting=true&date=' + day);
    assert.ok(!await valid('#location'));
    await owner.fill('#endTime', '09:00');
    assert.ok(!await valid('#endTime'));
    await owner.fill('#endTime', '10:00');
    assert.ok(await valid('#endTime'));
    const small = owner.locator('#roomList button').filter({hasText: '· 6 人'}).first();
    await small.click();
    assert.ok(await valid('#location'));
    await owner.click('#openPeople');
    for (let i = 0; i < 6; i++) await owner.locator('#peopleRows label').nth(i).click();
    await owner.click('#applyPeople');
    assert.ok(await small.isDisabled());
    assert.ok(!await valid('#roomId'));
    const disabled = () => owner.locator('#roomId').evaluate(el => !!el.tomselect.options[el.value].disabled);
    assert.ok(await disabled());
    await owner.locator('#roomId + .ts-wrapper .ts-control').focus();
    await owner.keyboard.press('Enter');
    await owner.locator('.ts-dropdown:visible .option.active[data-selectable]').waitFor();
    await owner.keyboard.press('Escape');
    await owner.locator('#chosenPeople button').first().click();
    await owner.locator('#roomList button.chosen:enabled').waitFor();
    assert.ok(!await disabled());
    assert.ok(await valid('#roomId'));
    console.log('PASS 联系方式、日程与会议时间、地点和会议室容量联动校验');
}

async function rooms(owner, admin, hr) {
    const meeting = '预订冲突校验 ' + token;
    const room = '小会议室 ' + token;
    const updated = '复核室 ' + token;
    const save = '#roomEditor button[type=submit]';
    const row = name => admin.locator('.desk-list .draft-row').filter({hasText: name});
    for (const person of [owner, hr]) {
        assert.equal((await person.request.get('/calendar/rooms')).status(), 403);
    }
    await admin.goto('/calendar/rooms');
    await admin.fill('#roomEditor #name', room);
    await admin.fill('#capacity', '8');
    await admin.click(save);
    await row(room).waitFor();
    await layouts(admin, '会议室列表');
    await row(room).getByText('编辑').click();
    await admin.waitForURL(url => url.searchParams.has('edit'));
    const stale = await admin.context().newPage();
    stale.setDefaultTimeout(7500);
    await stale.goto(admin.url());
    await admin.fill('#roomEditor #name', updated);
    await admin.fill('#capacity', '6');
    await admin.click(save);
    await row(updated).waitFor();
    await stale.fill('#capacity', '12');
    await stale.click(save);
    assert.match(await stale.innerText('#roomEditor [role=alert]'), /会议室已更新/);
    await stale.close();
    await owner.setViewportSize(mobile);
    await owner.goto('/dashboard');
    const quick = owner.locator('.shortcuts .quick-action');
    assert.deepEqual((await quick.allTextContents()).map(text => text.trim()),
        ['请假申请', '费用报销', '出差申请', '采购申请', '用印申请', '全部类型']);
    await quick.last().click();
    await owner.waitForURL('**/applications/new');
    await owner.click('.directory-row[href="/applications/new/room"]');
    await owner.waitForURL('**/applications/new/room');
    assert.ok(await owner.locator('#roomId').evaluate(el => el.required));
    await owner.goto('/applications/new/room?date=' + day);
    await layouts(owner, '会议室预约');
    await owner.fill('#title', meeting);
    await guests(owner);
    const choice = owner.locator('#roomList button').filter({hasText: updated});
    await choice.click();
    await owner.locator('#roomList button.chosen:enabled').waitFor();
    await owner.click('#eventForm button[type=submit]');
    await owner.waitForURL(/\/applications\/\d+$/);
    const originalRequest = new URL(owner.url()).pathname;
    await hr.goto(originalRequest);
    await hr.fill('#comment', '请补全议程');
    await hr.click('#decision button[value=return]');
    await hr.locator('.flash-success').waitFor();
    await owner.goto(originalRequest);
    await owner.click('a[href$="/revise"]');
    await owner.locator('#roomList button.chosen:enabled').waitFor();
    assert.match(await owner.innerText('#eventForm'), /请补全议程/);
    assert.equal(await owner.inputValue('#title'), meeting);
    assert.equal(await owner.locator('#chosenPeople button').count(), 2);
    await owner.fill('#notes', '核对交付清单、确认负责人');
    await owner.click('#eventForm .form-actions a');
    await owner.click('#discardApplication [value=cancel]');
    assert.equal(await owner.inputValue('#notes'), '核对交付清单、确认负责人');
    await approveRoom(owner, hr, async path => {
        assert.notEqual(path, originalRequest);
        assert.match(await owner.innerText('.business-summary'), /查看上一版/);
        await layouts(owner, '预约单');
        assert.ok((await owner.innerText('.business-summary')).includes(updated));
    });
    assert.equal(await owner.locator('.guest-row').count(), 2);
    await layouts(owner, '会议详情');

    // 保留冲突的原会议。重选同一会议室时，查找晚于冲突的可用时段，不发送第二次邀请。
    const suggest = await owner.context().newPage();
    suggest.setDefaultTimeout(7500);
    await suggest.setViewportSize(mobile);
    await suggest.goto('/calendar/new?meeting=true&date=' + day);
    await suggest.fill('#title', '下一次复盘');
    await suggest.locator('#roomId').evaluate((el, name) => {
        el.tomselect.setValue([...el.options].find(o => o.textContent.includes(name)).value);
    }, updated);
    await suggest.locator('#slotHint.conflicting').waitFor();
    assert.ok(await suggest.locator('#roomId').evaluate(el =>
        !el.validity.valid && el.tomselect.options[el.value].disabled));
    // 日期失焦时按钮不能在按下和松开之间消失。只发一次真实鼠标点击，避免自动重试掩盖首击丢失。
    await suggest.focus('#endDate');
    const findTimes = suggest.locator('#suggestTimes');
    await findTimes.waitFor();
    await findTimes.scrollIntoViewIfNeeded();
    const events = await findTimes.evaluateHandle(button => {
        const log = [];
        button.addEventListener('pointerdown', () => log.push('按下时焦点在 ' + document.activeElement.id), {once: true});
        button.addEventListener('click', () => log.push('点击'), {once: true});
        return log;
    });
    const bounds = await findTimes.boundingBox();
    await suggest.mouse.click(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2);
    assert.deepEqual(await events.jsonValue(), ['按下时焦点在 endDate', '点击'], '日期失焦后首次点击应打开时段建议');
    await events.dispose();
    const slot = suggest.locator('#suggestedTimes button').first();
    await slot.waitFor();
    await layouts(suggest, '共同空闲时间');
    const chosen = await slot.textContent();
    await slot.click();
    await suggest.locator('#slotHint:not(.conflicting)').waitFor();
    assert.ok(await suggest.locator('#roomId').evaluate(el =>
        el.validity.valid && !el.tomselect.options[el.value].disabled));
    const start = await suggest.inputValue('#startTime');
    assert.ok(chosen.includes(start) && chosen.includes(await suggest.inputValue('#endTime')));
    assert.notEqual((await suggest.inputValue('#startDate')) + start, day + '09:00');
    assert.equal(await suggest.inputValue('#title'), '下一次复盘');
    assert.equal(await suggest.inputValue('#startDate'), await suggest.inputValue('#endDate'));
    await suggest.close();
    console.log('PASS 冲突会议避让、共同空闲时段、手机选用建议与重新核对忙闲');
    await admin.setViewportSize(mobile);
    await row(updated).getByText('编辑').click();
    await admin.waitForURL(url => url.searchParams.has('edit'));
    await admin.fill('#capacity', '2');
    await admin.click(save);
    const conflict = await admin.innerText('#roomEditor [role=alert]');
    assert.match(conflict, /预订超过新容量/);
    assert.ok(conflict.includes(day) && conflict.includes('3 人') && !conflict.includes(meeting));
    assert.equal(await admin.inputValue('#capacity'), '2');
    assert.match(await row(updated).innerText(), /容纳 6 人/);
    await layouts(admin, '会议室缩容冲突');
    await owner.click('#cancelEvent button');
    await owner.click(confirm);
    await owner.waitForURL('**/calendar?date=' + day);
    await admin.click(save);
    await admin.locator('.flash-success').waitFor();
    assert.match(await row(updated).innerText(), /容纳 2 人/);
    await row(updated).getByRole('button', {name: '停用'}).click();
    await row(updated).getByRole('button', {name: '启用'}).waitFor();
    console.log('PASS 会议室权限、改名、旧版本拒绝、跨部门搜索保留选人、缩容冲突、取消后释放容量');
}
(async () => {
    const browser = await chromium.launch(process.env.CHROME_PATH
        ? {executablePath: process.env.CHROME_PATH} : {channel: 'chrome'});
    try {
        const [owner, manager, hr, admin] = await Promise.all([
            login(browser, 'zhangwei', '123456'), login(browser, 'manager', 'manager123'),
            login(browser, 'hr', 'hr123'), login(browser, 'admin', 'admin123')
        ]);
        await validateForms(owner);
        await work(owner, manager);
        await notices(owner, hr);
        await month(owner);
        await rooms(owner, admin, hr);
        assert.deepEqual(errors, []);
    } finally {
        await browser.close();
    }
})().catch(e => {console.error(e, errors); process.exitCode = 1;});
