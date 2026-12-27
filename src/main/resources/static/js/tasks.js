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
    const date = time.form.elements.dueDate;
    const adjusting = !!time.form.querySelector('[value="assign"]');
    const validate = () => {
        const invalid = time.value && !/^([01]\d|2[0-3]):[0-5]\d$/.test(time.value);
        // 已逾期的任务可以只转交负责人，不必同时改期。
        const unchanged = adjusting && date.value === date.defaultValue && time.value === time.defaultValue;
        const past = !unchanged && date.validity.valid && time.value &&
            Date.parse(date.value + 'T' + time.value + ':00+08:00') <= Date.now();
        time.setCustomValidity(invalid ? '请输入有效时间，如 09:30' : past ? '截止时间须晚于当前时间' : '');
        time.dispatchEvent(new Event('validitychange', { bubbles: true }));
    };
    if (window.IMask) {
        IMask(time, { mask: '00:00', overwrite: true, prepare: value => value.normalize('NFKC') }).on('accept', validate);
    } else time.addEventListener('input', validate);
    for (const event of ['change', 'validitychange']) date.addEventListener(event, validate);
    time.form.addEventListener('submit', event => {
        validate();
        if (!time.reportValidity()) event.preventDefault();
    });
    validate();
});
