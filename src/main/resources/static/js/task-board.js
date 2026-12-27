// 看板和详情复用同一套版本号、CSRF 和状态转换。在服务端确认前不挪动卡片。
FlowPage.register('task-board', ({signal, navigate, context, cleanup}) => {
    const board = document.getElementById('taskBoard');
    if (!board) return;
    const track = board.querySelector('.task-lanes');
    const lanes = [...track.children];
    const jumps = [...board.querySelectorAll('.task-lane-jump button')];
    const dialog = board.querySelector('#taskMoveDialog');
    const note = dialog.querySelector('textarea');
    const reduced = matchMedia('(prefers-reduced-motion: reduce)');
    const laneAt = () => Math.round(track.scrollLeft / (lanes[1].offsetLeft - lanes[0].offsetLeft));
    function jump(index, animate) {
        track.scrollTo({left: lanes[index].offsetLeft - lanes[0].offsetLeft,
            behavior: animate && !reduced.matches ? 'smooth' : 'instant'});
    }
    function indicate() {
        const index = laneAt();
        jumps.forEach((button, i) => button.setAttribute('aria-pressed', String(i === index)));
    }
    jumps.forEach((button, i) => button.addEventListener('click', () => jump(i, true)));
    track.addEventListener('scroll', indicate, {passive: true});
    const observer = new ResizeObserver(indicate);
    observer.observe(track);
    cleanup(() => observer.disconnect());
    const changed = context.card && document.getElementById(context.card);
    const lane = changed ? lanes.indexOf(changed.closest('.task-lane')) : context.lane;
    if (lane != null) jump(lane, false);
    indicate();

    // 翻页时保留其它列的页码，窄屏仍定位到当前列。
    track.addEventListener('click', event => {
        const link = event.target.closest('.task-lane-pages a');
        if (!link || event.button || event.metaKey || event.altKey || event.ctrlKey || event.shiftKey) return;
        event.preventDefault();
        const index = lanes.indexOf(link.closest('.task-lane'));
        navigate(link.href, {preserveScroll: true, context: {lane: index, firstCard: true}});
    });
    if (context.firstCard || changed) {
        // 导航恢复页面滚动位置后，再将操作焦点放回卡片。
        requestAnimationFrame(() => {
            if (signal.aborted) return;
            const target = (changed || lanes[lane]).querySelector('.task-card-link');
            target?.focus({preventScroll: true});
            target?.scrollIntoView({block: 'nearest', inline: 'nearest'});
        });
    }

    async function move(button, message = '') {
        const form = button.form;
        if (!form.isConnected || form.hasAttribute('aria-busy')) return;
        form.elements.note.value = message;
        const body = new URLSearchParams(new FormData(form, button));
        form.setAttribute('aria-busy', 'true');
        button.disabled = true;
        try {
            await navigate(form.action, {form, body, replace: true, preserveScroll: true,
                context: {lane: lanes.indexOf(button.closest('.task-lane')), card: button.closest('.task-card').id}});
        } finally {
            if (!signal.aborted) {
                form.removeAttribute('aria-busy');
                button.disabled = false;
            }
        }
    }
    let pending;
    track.addEventListener('submit', event => {
        const button = event.submitter;
        if (!button || !event.target.matches('.task-moves')) return;
        event.preventDefault();
        const returning = button.value === 'return';
        if (!returning && button.dataset.target !== 'REVIEW') return move(button);
        pending = button;
        dialog.querySelector('h2').textContent = button.textContent;
        dialog.querySelector('p').textContent = button.closest('.task-card').querySelector('h3').textContent;
        dialog.querySelector('label').textContent = returning ? '退回原因' : '完成说明（选填）';
        dialog.querySelector('[type=submit]').textContent = button.textContent;
        note.required = returning;
        note.value = '';
        note.setCustomValidity('');
        note.dispatchEvent(new Event('validitychange', {bubbles: true}));
        dialog.showModal();
    });
    note.addEventListener('input', () => note.setCustomValidity(note.required && !note.value.trim() ? '请填写退回原因' : ''));
    dialog.querySelector('[type=button]').addEventListener('click', () => dialog.close());
    dialog.addEventListener('submit', event => {
        event.preventDefault();
        if (!pending || !note.reportValidity()) return;
        dialog.close();
        move(pending, note.value.trim());
    });

    // 可移动目标直接取自卡片上有权使用的按钮；触屏、键盘也可使用同一操作。
    if (!matchMedia('(any-pointer: fine)').matches) return;
    let card;
    function finish() {
        card?.classList.remove('dragging');
        card = null;
        for (const lane of lanes) lane.classList.remove('can-drop', 'drop-here');
    }
    track.querySelectorAll('.task-moves').forEach(form => { form.closest('.task-card').draggable = true; });
    track.addEventListener('dragstart', event => {
        card = event.target.closest('.task-card[draggable=true]');
        if (!card) return;
        event.dataTransfer.effectAllowed = 'move';
        event.dataTransfer.setData('text/plain', '');
        card.classList.add('dragging');
        for (const lane of lanes) {
            if (card.querySelector('[data-target="' + lane.dataset.lane + '"]')) lane.classList.add('can-drop');
        }
    });
    track.addEventListener('dragover', event => {
        if (!card) return;
        const target = event.target.closest('.can-drop');
        for (const lane of lanes) lane.classList.toggle('drop-here', lane === target);
        if (!target) return;
        event.preventDefault();
        event.dataTransfer.dropEffect = 'move';
    });
    track.addEventListener('drop', event => {
        if (!card) return;
        event.preventDefault();
        const target = event.target.closest('.can-drop');
        const button = target && card.querySelector('[data-target="' + target.dataset.lane + '"]');
        finish();
        if (button) button.form.requestSubmit(button);
    });
    track.addEventListener('dragend', finish);
});
