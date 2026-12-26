(() => {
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
})();
