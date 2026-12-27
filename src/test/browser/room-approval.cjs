const assert = require('node:assert/strict');

// 两个入口必须进入同一张申请单，审批前仅申请人能从日历查看暂留时段。
module.exports = async function approveRoom(owner, hr, beforeApproval) {
    await owner.locator('#roomApproval').waitFor();
    assert.equal(await owner.innerText('#eventForm button[type=submit]'), '提交审批');
    await owner.click('#eventForm button[type=submit]');
    await owner.waitForURL(/\/applications\/\d+$/);
    const path = new URL(owner.url()).pathname;
    await owner.locator('#reservationCalendar').waitFor();
    assert.match(await owner.innerText('.business-summary'), /时段已暂留/);
    assert.equal(await owner.locator('#bookedMeeting').count(), 0);
    if (beforeApproval) await beforeApproval(path);
    await hr.goto(path);
    assert.match(await hr.innerText('.business-summary'), /会议室[\s\S]+预约时段[\s\S]+参会人数/);
    await hr.fill('#comment', '已核对场地及人数');
    await hr.click('#decision button[value=approve]');
    await hr.locator('.flash-success').waitFor();
    await owner.goto(path);
    await owner.click('#bookedMeeting');
    await owner.waitForURL(/\/calendar\/events\/\d+$/);
    assert.equal(await owner.getAttribute('#roomApplication', 'href'), path);
};
