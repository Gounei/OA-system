'use strict';
FlowPage.register('minutes', () => {
    const form = document.getElementById('minutesEditor');
    if (!form) return;
    const field = document.getElementById('minutesContent');
    const count = document.getElementById('minutesCount');
    field.addEventListener('input', () => {
        count.textContent = field.value.length + ' / ' + field.maxLength;
    });
    // 与全局确认框共用原表单，发布前明确受众，暂存草稿无需二次确认。
    form.addEventListener('submit', event => {
        if (event.submitter?.value === 'publish') {
            form.dataset.action = '发布纪要';
            form.dataset.confirm = '发布后，未拒绝邀请的参会人将收到通知，可查看本次纪要和历史版本。';
            form.dataset.safe = 'true';
        } else {
            delete form.dataset.confirm;
        }
    });
});
