FlowPage.register('tasks', () => {
    const due = document.getElementById('due');
    due?.addEventListener('change', () => due.form.requestSubmit());

    const transfer = document.getElementById('transferHint');
    if (transfer) {
        const assignee = document.getElementById('assigneeId');
        const update = () => { transfer.hidden = !assignee.value || assignee.value === transfer.dataset.assignee; };
        assignee.addEventListener('change', update);
        update();
    }

    const time = document.getElementById('dueTime');
    if (!time) return;
    const validate = () => {
        time.setCustomValidity(time.value && !/^([01]\d|2[0-3]):[0-5]\d$/.test(time.value) ? '请输入有效时间，如 09:30' : '');
        time.dispatchEvent(new Event('validitychange', { bubbles: true }));
    };
    if (window.IMask) {
        IMask(time, { mask: '00:00', overwrite: true, prepare: value => value.normalize('NFKC') }).on('accept', validate);
    } else time.addEventListener('input', validate);
    validate();
});
