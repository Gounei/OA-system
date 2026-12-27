FlowPage.register('tasks', () => {
    const due = document.getElementById('due');
    due?.addEventListener('change', () => due.form.requestSubmit());

    const assignee = document.getElementById('assigneeId');
    const transfer = document.getElementById('transferHint');
    const review = document.querySelector('.work-review-option');
    const team = document.getElementById('collaboratorIds');
    if (assignee) {
        // 同一人只承担一个角色。切换负责人时也同步已加载的通讯录选项。
        let excluded;
        const updateTeam = () => {
            if (!team) return;
            const id = assignee.value;
            team.dataset.exclude = id;
            const control = team.tomselect;
            if (!control) {
                for (const option of team.options) {
                    option.disabled = option.value === id;
                    if (option.disabled) option.selected = false;
                }
                return;
            }
            if (excluded && excluded.value !== id) {
                control.addOption(excluded);
                excluded = null;
            }
            if (control.options[id]) {
                excluded = control.options[id];
                control.removeOption(id);
            }
        };
        function update() {
            if (transfer) transfer.hidden = !assignee.value || assignee.value === transfer.dataset.assignee;
            if (review) {
                review.hidden = !assignee.value || assignee.value === review.dataset.creator;
                review.querySelector('input[type=checkbox]').disabled = review.hidden;
            }
            updateTeam();
        }
        assignee.addEventListener('change', update);
        team?.tomselect?.on('load', updateTeam);
        update();
    }

    const time = document.getElementById('dueTime');
    if (!time) return;
    const date = time.form.elements.dueDate;
    const adjusting = !!time.form.querySelector('[value="update"]');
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
        const mask = IMask(time, { mask: '00:00', overwrite: true, prepare: value => value.normalize('NFKC') }).on('accept', validate);
        time.form.addEventListener('reset', () => {
            mask.value = time.defaultValue;
            date.dispatchEvent(new CustomEvent('datechosen', {detail: date.defaultValue}));
        });
    } else time.addEventListener('input', validate);
    for (const event of ['change', 'validitychange']) date.addEventListener(event, validate);
    time.form.addEventListener('submit', event => {
        validate();
        if (!time.reportValidity()) event.preventDefault();
    });
    validate();
});

FlowPage.register('tasks', () => {
    const record = document.querySelector('.task-record');
    if (!record) return;
    const more = document.getElementById('moreSteps');
    if (more) {
        const earlier = [...document.querySelectorAll('#taskSteps li')].slice(4);
        function expand(open) {
            earlier.forEach(item => { item.hidden = !open; });
            more.setAttribute('aria-expanded', String(open));
            more.textContent = open ? '收起记录' : '查看更早记录（' + earlier.length + '）';
        }
        expand(false);
        more.hidden = false;
        more.addEventListener('click', () => expand(more.getAttribute('aria-expanded') !== 'true'));
    }

    // 多个子任务共用一个编辑器。校验失败时保留服务器返回的草稿。
    function preparePart(dialog, form, button) {
        const fields = form.elements;
        if (button) {
            fields.subtaskId.value = button.dataset.part || '';
            fields.subtaskTitle.value = button.closest('li')?.querySelector('.part-name').textContent || '';
            const owner = fields.subtaskAssigneeId;
            owner.value = button.dataset.owner || dialog.dataset.defaultOwner;
            owner.dispatchEvent(new Event('change', {bubbles: true}));
            const error = form.querySelector('[role=alert]');
            if (error) error.hidden = true;
        }
        const editing = !!fields.subtaskId.value;
        const label = editing ? '编辑子任务' : '添加子任务';
        dialog.setAttribute('aria-label', label);
        dialog.querySelector('h2').textContent = label;
        const submit = form.querySelector('[name=operation]');
        if (submit) {
            // 重新从最新列表打开时，已用当前子任务覆盖旧草稿，可恢复正常提交。
            if (button) {
                submit.hidden = submit.disabled = false;
                form.querySelector('.work-buttons a')?.remove();
            }
            submit.value = editing ? 'updateSubtask' : 'addSubtask';
            submit.textContent = editing ? '保存' : '添加';
        }
    }

    for (const dialog of record.querySelectorAll('.work-dialog')) {
        const form = dialog.querySelector('form');
        const controls = [...form.querySelectorAll('select')].filter(el => el.tomselect);
        // 多选 getValue() 返回控件内部数组，不能引用它保存编辑前的成员名单。
        const initial = controls.map(({tomselect}) => tomselect.items.map(id => ({
            value: id, text: tomselect.options[id].text
        })));
        const show = button => {
            if (dialog.id === 'subtaskEditor') preparePart(dialog, form, button);
            dialog.showModal();
            dialog.querySelector('.work-dialog-body').scrollTop = 0;
            form.querySelector('input[type=text],textarea')?.focus({preventScroll: true});
        };
        for (const trigger of record.querySelectorAll('[data-task-dialog="' + dialog.id + '"]')) {
            trigger.addEventListener('click', () => show(trigger));
        }
        dialog.addEventListener('click', event => {
            if (event.target.closest('[data-dismiss-task]')) dialog.close();
            if (event.target !== dialog) return;
            const box = dialog.getBoundingClientRect();
            if (event.clientX < box.left || event.clientX > box.right ||
                event.clientY < box.top || event.clientY > box.bottom) dialog.close();
        });
        dialog.addEventListener('close', () => {
            if (!dialog.isConnected) return;
            form.reset();
            for (const field of form.querySelectorAll('.is-invalid')) {
                field.classList.remove('is-invalid');
                const group = field.closest('.form-field');
                group?.querySelector('[aria-invalid]')?.setAttribute('aria-invalid', 'false');
                const error = group?.querySelector('.field-error');
                if (error) error.hidden = true;
            }
            controls.forEach((el, i) => {
                el.tomselect.close();
                el.tomselect.addOptions(initial[i]);
                el.tomselect.setValue(initial[i].map(option => option.value), true);
                el.dispatchEvent(new Event('change', {bubbles: true}));
            });
        });
        if (record.dataset.dialog === dialog.id) show();
    }
});
