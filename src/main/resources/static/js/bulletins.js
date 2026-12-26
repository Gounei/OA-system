FlowPage.register('bulletins', () => {
    const form = document.getElementById('bulletinForm');
    const body = form.elements.content;
    const departments = [...form.querySelectorAll('.bulletin-choices [data-members]')];
    const search = document.getElementById('deptQuery');
    const count = document.getElementById('audienceCount');
    const length = document.getElementById('bulletinLength');
    const error = document.getElementById('deptError');
    const all = form.querySelector('[data-total]');
    const signatureHint = document.getElementById('signatureHint');

    const update = () => {
        error.hidden = true;
        const selected = departments.filter(item => item.checked);
        const size = all.checked ? Number(all.dataset.total)
            : selected.reduce((n, item) => n + Number(item.dataset.members), 0);
        const audience = all.checked ? '全体员工' : selected.length + ' 个部门';
        count.textContent = audience + ' · 预计通知 ' + size + ' 人';
        const requiresSignature = form.elements.signatureRequired.checked;
        signatureHint.hidden = !requiresSignature;
        form.dataset.confirm = count.textContent + (requiresSignature ? '，需签收。' : '。')
            + '以发布时在职人员为准，发布后原文不可修改。';
    };
    const updateLength = () => { length.textContent = body.value.length.toLocaleString('zh-CN') + ' / 10,000 字'; };
    if (search) {
        search.hidden = false;
        search.addEventListener('input', () => {
            const term = search.value.trim().toLowerCase();
            const labels = departments.map(input => input.closest('label'));
            for (const label of labels) label.hidden = !label.querySelector('span').textContent.toLowerCase().includes(term);
            document.getElementById('deptEmpty').hidden = labels.some(label => !label.hidden);
        });
    }
    form.addEventListener('submit', event => {
        if (all.checked) return;
        const size = departments.filter(item => item.checked).length;
        if (size > 0 && size <= 100) return;
        event.preventDefault();
        event.stopPropagation();
        error.textContent = size === 0 ? '请至少选择一个接收部门' : '一次最多选择 100 个部门';
        error.hidden = false;
        error.scrollIntoView({block: 'nearest'});
    });
    body.addEventListener('input', updateLength);
    form.addEventListener('change', update);
    update();
    updateLength();
});
