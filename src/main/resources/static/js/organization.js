FlowPage.register('organization', ({cleanup}) => {
    const relationHint = document.querySelector('[data-move-impact]');
    if (relationHint) {
        const parent = document.getElementById('parentId');
        const initial = parent.value;
        parent.addEventListener('change', () => { relationHint.hidden = parent.value === initial; });
    }

    const tree = document.querySelector('.organization');
    if (!tree) return;
    const toggles = [...tree.querySelectorAll('.org-toggle')];
    if (!toggles.length) return;
    const rows = [...tree.querySelectorAll('.org-unit')];
    const all = tree.querySelector('.org-toggle-all');

    function refresh() {
        // 先序排列，收起父节点时保留下级各自的展开状态。
        let collapsedDepth = Infinity;
        for (const row of rows) {
            const depth = Number(row.dataset.depth);
            row.hidden = depth > collapsedDepth;
            if (row.hidden) continue;
            const button = row.querySelector('.org-toggle');
            collapsedDepth = button?.getAttribute('aria-expanded') === 'false' ? depth : Infinity;
        }
        all.textContent = toggles.every(t => t.getAttribute('aria-expanded') === 'true') ? '全部收起' : '全部展开';
    }

    all.hidden = false;
    all.addEventListener('click', () => {
        const expand = toggles.some(t => t.getAttribute('aria-expanded') === 'false');
        toggles.forEach(t => t.setAttribute('aria-expanded', String(expand)));
        refresh();
    });
    for (const button of toggles) {
        button.hidden = false;
        button.addEventListener('click', () => {
            button.setAttribute('aria-expanded', String(button.getAttribute('aria-expanded') !== 'true'));
            refresh();
        });
    }
});

FlowPage.register('organization', ({cleanup}) => {
    const preview = document.querySelector('[data-lead-check]');
    if (!preview) return;
    const manager = document.getElementById('managerId');
    const delegate = document.getElementById('delegateId');
    const initial = [manager.value, delegate.value].join('/');
    const message = preview.querySelector('[role=status]');
    const submit = manager.form.querySelector('button[type=submit]');
    let pending;
    cleanup(() => pending?.abort());

    async function check() {
        pending?.abort();
        if (manager.value && manager.value === delegate.value) {
            message.textContent = '部门负责人与代理经理不能为同一人';
            message.classList.add('danger');
            preview.hidden = false;
            submit.disabled = true;
            return;
        }
        preview.hidden = true;
        submit.disabled = false;
        if (!preview.dataset.approvalPreview || [manager.value, delegate.value].join('/') === initial) return;
        const request = new AbortController();
        pending = request;
        const params = new URLSearchParams({managerId: manager.value, delegateId: delegate.value});
        try {
            const response = await fetch(preview.dataset.approvalPreview + '?' + params, {
                signal: request.signal, headers: {Accept: 'application/json'}
            });
            const result = await response.json();
            if (request.signal.aborted) return;
            const blocked = result.blocked > 0 || response.status === 400;
            message.classList.toggle('danger', blocked);
            message.textContent = result.message;
            preview.hidden = !result.message;
            submit.disabled = blocked;
        } catch (error) {
            if (request.signal.aborted) return;
            message.classList.remove('danger');
            message.textContent = '审批影响预览暂时不可用，保存时将重新检查。';
            preview.hidden = false;
        }
    }

    manager.addEventListener('change', check);
    delegate.addEventListener('change', check);
    check();
});
