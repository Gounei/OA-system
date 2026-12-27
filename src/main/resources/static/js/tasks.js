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

// 真实流转可反复重开、转交。初次定位到最新节点，历史节点可查看当时的操作说明。
FlowPage.register('tasks', ({cleanup}) => {
    const steps = document.getElementById('taskSteps');
    if (!steps) return;
    const controls = document.querySelector('.flow-controls');
    const [previous, next] = controls.querySelectorAll('button');
    const info = document.getElementById('stepInfo');
    const buttons = [...steps.querySelectorAll('button')];
    const reduced = matchMedia('(prefers-reduced-motion: reduce)');
    const behavior = () => reduced.matches ? 'instant' : 'smooth';
    function update() {
        const limit = steps.scrollWidth - steps.clientWidth;
        controls.hidden = limit < 2;
        previous.disabled = steps.scrollLeft <= 1;
        next.disabled = steps.scrollLeft >= limit - 1;
    }
    function move(direction) {
        const stride = steps.firstElementChild.offsetWidth;
        const count = Math.max(1, Math.floor(steps.clientWidth / stride) - 1);
        steps.scrollBy({left: direction * stride * count, behavior: behavior()});
    }
    previous.addEventListener('click', () => move(-1));
    next.addEventListener('click', () => move(1));
    steps.addEventListener('scroll', update, {passive: true});
    steps.addEventListener('click', event => {
        const step = event.target.closest('button');
        if (!step) return;
        const open = step.getAttribute('aria-expanded') !== 'true';
        for (const button of buttons) button.setAttribute('aria-expanded', String(open && button === step));
        info.hidden = !open;
        info.replaceChildren();
        if (open) {
            info.append(step.nextElementSibling.content.cloneNode(true));
            step.scrollIntoView({block: 'nearest', inline: 'nearest', behavior: behavior()});
        }
    });
    steps.addEventListener('keydown', event => {
        const index = buttons.indexOf(event.target);
        if (index === -1) return;
        if (event.key === 'Escape') {
            steps.querySelector('[aria-expanded=true]')?.click();
            return;
        }
        const targets = {ArrowLeft: index - 1, ArrowRight: index + 1, Home: 0, End: buttons.length - 1};
        if (!Object.hasOwn(targets, event.key)) return;
        event.preventDefault();
        buttons[targets[event.key]]?.focus();
    });
    steps.scrollLeft = steps.scrollWidth;
    update();
    const observer = new ResizeObserver(update);
    observer.observe(steps);
    cleanup(() => observer.disconnect());
});
