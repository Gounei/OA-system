FlowPage.register('application-list', ({signal}) => {
    const form = document.querySelector('.application-filters');
    if (!form) return;
    const {from, to} = form.elements;
    const options = form.querySelectorAll('.period-options button');
    const toggle = form.querySelector('.filter-toggle');
    const label = toggle.querySelector('span');
    const keyword = form.elements.keyword;
    const fullHint = keyword.placeholder;
    const narrow = window.matchMedia('(max-width: 550px)');
    const fitHint = () => { keyword.placeholder = narrow.matches ? '搜索申请' : fullHint; };
    narrow.addEventListener('change', fitHint, {signal});
    fitHint();

    function expand(open) {
        if (!open && !form.reportValidity()) return;
        toggle.setAttribute('aria-expanded', String(open));
        label.textContent = open ? '收起' : '筛选';
        form.classList.toggle('compact', !open);
    }
    toggle.hidden = false;
    toggle.addEventListener('click', () => expand(form.classList.contains('compact')));
    if (!from.value && !to.value && !form.elements.type.value && !form.elements.status.value) expand(false);

    function refresh() {
        const active = Array.from(options).find(o => from.value === (o.dataset.start || '') && to.value === (o.dataset.end || ''));
        for (const option of options) option.setAttribute('aria-pressed', String(option === active));
    }

    form.addEventListener('input', event => {
        if (event.target === from || event.target === to) document.getElementById('dateError')?.remove();
        refresh();
    });
    form.addEventListener('change', refresh);
    window.addEventListener('pageshow', refresh, {signal});
    to.addEventListener('keydown', event => {
        if (event.key === 'Enter' && !event.isComposing) {
            event.preventDefault();
            form.requestSubmit(form.querySelector('.filter-actions button'));
        }
    });
    refresh();
});
