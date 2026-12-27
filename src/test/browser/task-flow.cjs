// 在独立的演示库中创建和流转任务，不向外部系统发送消息。
const {chromium} = require('playwright-core');
const assert = require('node:assert/strict');
const baseURL = process.env.OA_E2E_URL || '';
assert.match(baseURL, /^http:\/\/127\.0\.0\.1:\d+$/);
assert.notEqual(new URL(baseURL).port, '8090');

async function run(browser) {
    const page = await browser.newPage({baseURL, viewport: {width: 1360, height: 880}});
    page.setDefaultTimeout(8000);
    const errors = [], reloads = [];
    page.on('pageerror', e => errors.push(e.message));
    page.on('response', r => { if (r.status() >= 500) errors.push(r.status() + ' ' + r.url()); });
    await page.goto('/login');
    await page.fill('#username', 'zhangwei');
    await page.fill('#password', '123456');
    await page.click('.login-submit');
    await page.waitForURL('**/dashboard');
    page.on('request', r => { if (r.isNavigationRequest()) reloads.push(r.url()); });
    await page.click('#sidebar [href="/tasks"]');
    await page.click('a[href="/tasks/new"]');
    await page.fill('#title', '核对华东区域交付清单');
    await page.fill('#details', '请逐项核对交付日期和验收人，标注待补充的材料。');
    const choose = name => page.locator('#assigneeId').evaluate((el, name) => {
        const option = [...el.options].find(o => o.textContent.includes(name));
        el.tomselect.setValue(option.value);
    }, name);
    await choose('周启航');
    await page.click('.work-editor button[type=submit]');
    const steps = page.locator('#taskSteps > li');
    const verify = async (...kinds) => {
        kinds.reverse();
        await page.waitForFunction(expected => {
            const list = document.querySelectorAll('#taskSteps > li');
            return list.length === expected.length && list[0].dataset.kind === expected[0];
        }, kinds);
        assert.deepEqual(await steps.evaluateAll(list => list.map(step => step.dataset.kind)), kinds);
        assert.equal(await page.locator('#taskSteps [aria-current=step]').count(), 1);
        assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    };
    await verify('create');
    assert.match(await page.innerText('.work-meta'), /周启航/);
    const edit = page.locator('[data-task-dialog=taskEditor]');
    const before = await page.locator('.task-flow').boundingBox();
    await edit.click();
    await page.fill('#title', '临时修改');
    await page.keyboard.press('Escape');
    await page.locator('#taskEditor').waitFor({state: 'hidden'});
    assert.deepEqual(await page.locator('.task-flow').boundingBox(), before);
    await edit.click();
    assert.equal(await page.inputValue('#title'), '核对华东区域交付清单');
    await page.click('#assigneeId + .ts-wrapper .ts-control');
    await page.locator('#taskEditor > .ts-dropdown .option').first().waitFor();
    await page.keyboard.press('Escape');
    assert.ok(await page.isVisible('#taskEditor'));
    await page.click('#taskEditor .date-picker input');
    await page.locator('#taskEditor .air-datepicker.-active- .air-datepicker-cell.-selected-').first().click();
    const save = page.locator('#taskEditor button[value=update]');
    const position = await save.boundingBox();
    await choose('张伟');
    assert.deepEqual(await save.boundingBox(), position);
    await page.click('button[value=update]');
    await verify('create', 'transfer');
    await page.click('button[value=start]');
    await verify('create', 'transfer', 'start');
    assert.match(await page.innerText('#taskSteps [data-kind=transfer]'), /周启航 → 张伟/);
    await page.fill('textarea[name=note]', '核对进度记录，非状态变更');
    await page.click('button[value=comment]');
    await page.locator('.work-history article').filter({hasText: '核对进度记录'}).waitFor();
    await verify('create', 'transfer', 'start');
    await page.click('button[value=complete]');
    await verify('create', 'transfer', 'start', 'complete');
    await page.click('button[value=reopen]');
    await verify('create', 'transfer', 'start', 'complete', 'reopen');
    await page.setViewportSize({width: 360, height: 800});
    await page.click('button[value=cancel]');
    await page.click('#confirmDialog [value=confirm]');
    await verify('create', 'transfer', 'start', 'complete', 'reopen', 'cancel');
    assert.equal(await page.locator('#taskSteps > li:visible').count(), 4);
    await page.locator('#moreSteps').press('Enter');
    assert.equal(await page.locator('#taskSteps > li:visible').count(), 6);
    assert.ok(await steps.last().isVisible());
    await page.locator('#moreSteps').press('Space');
    assert.ok(await steps.last().isHidden());
    assert.deepEqual(reloads, []);
    assert.deepEqual(errors, []);
    console.log('PASS 任务流转图、操作详情、进展隔离、重开和取消、窄屏与键盘', page.url());
}

async function collaboration(browser) {
    const errors = [];
    async function login(user, password) {
        const page = await browser.newPage({baseURL, viewport: {width: 1400, height: 900}});
        page.setDefaultTimeout(8000);
        page.on('pageerror', e => errors.push(e.message));
        page.on('response', r => { if (r.status() >= 500) errors.push(r.status() + ' ' + r.url()); });
        await page.goto('/login');
        await page.fill('#username', user);
        await page.fill('#password', password);
        await page.click('.login-submit');
        await page.waitForURL('**/dashboard');
        return page;
    }
    const [owner, lead, partner] = await Promise.all([
        login('zhangwei', '123456'), login('manager', 'manager123'), login('wangfang', '123456')
    ]);
    const title = '华东区域交付材料复核';
    const keyword = encodeURIComponent(title);
    const board = '/tasks?view=board&keyword=' + keyword;
    await owner.goto('/tasks?scope=created&state=open&due=week&keyword=' + keyword);
    await owner.click('.page-head a[href^="/tasks/new"]');
    await owner.click('.work-editor .work-buttons a');
    await owner.locator('.work-tabs').waitFor();
    assert.equal(await owner.innerText('.work-tabs [aria-current]'), '我管理的');
    assert.equal(await owner.innerText('.work-tools [aria-current]'), '待开始');
    assert.equal(await owner.inputValue('#due'), 'week');
    assert.equal(await owner.inputValue('[name=keyword]'), title);
    await owner.goto(board + '&scope=created');
    await owner.click('.page-head a[href^="/tasks/new"]');
    await owner.fill('#title', title);
    await owner.fill('#details', '核对发运明细，汇总客户签收材料后提交验收。');
    assert.ok(await owner.isHidden('.work-review-option'));
    await owner.click('#assigneeId + .ts-wrapper .ts-control');
    await owner.locator('.ts-dropdown:visible .option').filter({hasText: '周启航'}).click();
    await owner.check('[name=reviewRequired]');
    await owner.click('.work-collaborators .ts-control');
    assert.equal(await owner.locator('.ts-dropdown:visible .option').filter({hasText: '周启航'}).count(), 0);
    await owner.locator('.ts-dropdown:visible .option').filter({hasText: '王芳'}).click();
    await owner.click('h1');
    await owner.click('.work-editor button[type=submit]');
    await owner.waitForURL(url => /^\/tasks\/\d+$/.test(url.pathname));
    assert.equal(new URL(owner.url()).searchParams.get('view'), 'board');
    assert.equal(new URL(await owner.locator('.back-link').getAttribute('href'), baseURL).searchParams.get('keyword'), title);
    const path = new URL(owner.url()).pathname;
    async function progress(message) {
        await partner.goto(path);
        await partner.fill('.work-history textarea', message);
        await partner.click('[value=comment]');
        await partner.locator('.work-history article').filter({hasText: message}).waitFor();
    }
    async function confirmAfterUpdate(page, draft, message) {
        await page.fill('#taskMoveNote', draft);
        await progress(message);
        await page.click('#taskMoveDialog [type=submit]');
        await page.locator('#taskMoveDialog .task-move-conflict').filter({hasText: message}).waitFor();
        assert.equal(await page.inputValue('#taskMoveNote'), draft);
        assert.equal(new URL(page.url()).searchParams.get('keyword'), title);
        await page.click('#taskMoveDialog [type=submit]');
    }
    assert.match(await owner.innerText('.work-people'), /王芳/);
    await owner.click('[data-task-dialog=taskEditor]');
    await owner.click('#taskEditor .work-collaborators .ts-control');
    await owner.locator('#taskEditor > .ts-dropdown:visible .option').first().waitFor();
    await owner.keyboard.press('Escape');
    // 把协作人临时选作负责人再放弃，原有多选值、可见标签和提交字段都要恢复。
    const team = () => owner.locator('#collaboratorIds').evaluate(el => new FormData(el.form).getAll(el.name));
    const selected = await team();
    assert.equal(selected.length, 1);
    await owner.locator('#assigneeId').evaluate((el, id) => el.tomselect.setValue(id), selected[0]);
    assert.deepEqual(await team(), []);
    await owner.click('#taskEditor [aria-label="关闭"]');
    await owner.click('[data-task-dialog=taskEditor]');
    await owner.locator('.work-collaborators .item').filter({hasText: '王芳'}).waitFor();
    assert.deepEqual(await team(), selected);
    await owner.click('#taskEditor [aria-label="关闭"]');

    // 编辑冲突只限制本次修改，关闭后可以直接在最新任务上添加子任务。
    await owner.click('[data-task-dialog=taskEditor]');
    await owner.fill('#title', '暂存的修改');
    await progress('核对签收人名单。');
    await owner.click('#taskEditor [value=update]');
    await owner.locator('#taskEditor .work-buttons a').waitFor();
    assert.equal(await owner.inputValue('#title'), '暂存的修改');
    await owner.click('#taskEditor [aria-label="关闭"]');
    assert.equal(await owner.innerText('.work-summary h1'), title);
    await owner.click('[data-task-dialog=subtaskEditor]:not([data-part])');
    assert.equal(await owner.locator('#subtaskEditor .work-buttons a').count(), 0);
    await owner.fill('#subtaskTitle', '整理回执');
    await owner.click('button[value=addSubtask]');
    await owner.locator('.work-parts li').filter({hasText: '周启航'}).waitFor();
    await owner.click('.work-parts [data-part]');
    assert.equal(await owner.inputValue('#subtaskTitle'), '整理回执');
    await owner.fill('#subtaskTitle', '整理客户签收回执');
    await owner.click('#subtaskAssigneeId + .ts-wrapper .ts-control');
    await owner.locator('#subtaskEditor .option').filter({hasText: '王芳'}).click();
    await owner.click('button[value=updateSubtask]');
    await owner.locator('.work-parts li').filter({hasText: '王芳'}).waitFor();
    assert.equal(await owner.locator('.work-parts li').count(), 1);

    await lead.goto(board);
    assert.equal(await lead.locator('.task-card [value=complete]').count(), 0);
    await lead.locator('#lane-OPEN .task-card').dragTo(lead.locator('#lane-DOING h2'));
    await lead.locator('#lane-DOING .task-card-link').click();
    assert.ok(await lead.locator('[data-task-dialog=submitReview]').isDisabled());
    assert.match(await lead.innerText('#workRemaining'), /1 项/);
    await lead.click('.back-link');
    await lead.locator('#lane-DOING .task-card').waitFor();
    assert.equal(new URL(lead.url()).searchParams.get('keyword'), title);

    await partner.setViewportSize({width: 375, height: 800});
    await partner.goto(board + '&scope=collaborating');
    await partner.click('[aria-controls=lane-DOING]');
    await partner.locator('#lane-DOING .task-card-link').click();
    await partner.locator('.work-parts li').waitFor();
    assert.equal(await partner.locator('.work-actions, [data-task-dialog=taskEditor]').count(), 0);
    assert.ok(await partner.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    await partner.fill('.work-history textarea', '客户回执已归档。');
    await partner.click('[value=comment]');
    await partner.locator('.work-history article').filter({hasText: '客户回执已归档'}).waitFor();
    await partner.click('.work-parts [role=checkbox]');
    await partner.locator('.work-parts [aria-checked=true]').waitFor();
    await lead.reload();
    await lead.locator('#lane-DOING [value=complete]').press('Enter');
    await confirmAfterUpdate(lead, '已汇总首批回执。', '首批回执复核完成。');
    await lead.locator('#lane-REVIEW .task-card').waitFor();
    assert.equal(await lead.locator('[value=accept]').count(), 0);

    await owner.goto('/todos?kind=task&q=' + keyword);
    await owner.locator('.todo-entry').filter({hasText: '去验收'}).click();
    await owner.locator('#taskSteps [data-kind=review]').filter({hasText: '已汇总首批回执'}).waitFor();
    await owner.click('[data-task-dialog=returnTask]');
    await owner.click('#returnTask [value=return]');
    assert.ok(await owner.isVisible('#returnTask'));
    await owner.fill('#returnTaskNote', '请补充第二批签收日期。');
    await owner.click('#returnTask [value=return]');
    await owner.locator('.work-state[data-state=DOING]').waitFor();

    await lead.goto(path);
    assert.match(await lead.innerText('#taskSteps [data-kind=return]'), /第二批签收日期/);
    await lead.click('[data-task-dialog=submitReview]');
    await lead.fill('#submitReviewNote', '已补齐第二批签收日期。');
    await lead.click('#submitReview [value=complete]');
    await lead.locator('.work-state[data-state=REVIEW]').waitFor();
    await owner.goto(board + '&scope=created');
    await owner.click('#lane-REVIEW [value=return]');
    await confirmAfterUpdate(owner, '请附上签收单号。', '已确认第二批签收日期。');
    await owner.locator('#lane-DOING .task-card').waitFor();
    await lead.goto(path);
    await lead.locator('#taskSteps [data-kind=return]').filter({hasText: '请附上签收单号。'}).waitFor();
    await lead.click('[data-task-dialog=submitReview]');
    await lead.fill('#submitReviewNote', '已补充签收单号。');
    await lead.click('#submitReview [value=complete]');
    await lead.locator('.work-state[data-state=REVIEW]').waitFor();
    await owner.reload();
    await owner.click('#lane-REVIEW [value=accept]');
    await owner.click('#lane-DONE .task-card-link');
    await owner.locator('.work-state[data-state=DONE]').waitFor();
    assert.deepEqual(await owner.locator('#taskSteps li').evaluateAll(items => items.map(item => item.dataset.kind)),
        ['accept', 'review', 'return', 'review', 'return', 'review', 'start', 'create']);
    assert.deepEqual(errors, []);
    console.log('PASS 列表筛选、三人协作、看板拖放、编辑冲突与子任务、验收和退回草稿冲突重试、验收通过');
}

(async () => {
    const browser = await chromium.launch(process.env.CHROME_PATH
        ? {executablePath: process.env.CHROME_PATH} : {channel: 'chrome'});
    try { await run(browser); await collaboration(browser); } finally { await browser.close(); }
})().catch(e => { console.error(e); process.exitCode = 1; });
