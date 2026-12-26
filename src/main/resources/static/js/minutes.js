(() => {
    'use strict';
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
            form.dataset.confirm = '未拒绝邀请的参会人将收到通知，发布版本会保留在历史记录中。';
            form.dataset.safe = 'true';
        } else {
            delete form.dataset.confirm;
        }
    });
})();
