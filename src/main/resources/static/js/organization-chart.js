FlowPage.register('organization-chart', ({push, replace, onPop}) => {
    const chart = document.getElementById('orgChart');
    if (!chart) return;
    const list = document.getElementById('orgList');
    const views = document.querySelector('.org-views');
    const canvas = chart.querySelector('.org-chart-canvas');
    const locator = chart.querySelector('#orgLocate');
    const mine = chart.querySelector('[data-org-mine]');
    const all = chart.querySelector('[data-org-all]');
    const home = chart.querySelector('[data-org-home]');
    const buttons = [...chart.querySelectorAll('[data-org-toggle]')];
    const nodes = new Map();

    // 两个入口复用同一份已按权限渲染的部门快照，按真实上级组装，不以名称推断归属。
    for (const node of chart.querySelectorAll('[data-org-id]')) {
        nodes.set(node.dataset.orgId, node);
        const parent = node.dataset.parent;
        if (parent) document.getElementById('orgChildren-' + parent).append(node);
    }
    const groups = new Map(buttons.map(button => [button, document.getElementById(button.getAttribute('aria-controls'))]));
    const expanded = button => button.getAttribute('aria-expanded') === 'true';
    function toggle(button, open) {
        button.setAttribute('aria-expanded', String(open));
        groups.get(button).hidden = !open;
    }
    function refresh() {
        all.textContent = buttons.every(expanded) ? '全部收起' : '全部展开';
        // 每展开一组下级，就把父级占用的一列分给可见的下级。
        let columns = 1;
        for (const group of groups.values()) {
            if (!group.closest('[hidden]')) columns += group.childElementCount - 1;
        }
        canvas.style.setProperty('--columns', Math.max(columns, 1));
    }
    for (const button of buttons) {
        button.addEventListener('click', () => {
            const left = button.getBoundingClientRect().left;
            toggle(button, !expanded(button));
            refresh();
            // 收起宽分支后，尽量让当前操作的节点留在原来的位置。
            canvas.scrollLeft += button.getBoundingClientRect().left - left;
        });
    }
    all.hidden = buttons.length < 2;
    all.addEventListener('click', () => {
        const open = !buttons.every(expanded);
        for (const button of buttons) toggle(button, open || button.dataset.orgToggle === 'company');
        refresh();
        center(buttons[0]);
    });

    function center(element) {
        const bounds = canvas.getBoundingClientRect();
        const rect = element.getBoundingClientRect();
        canvas.scrollLeft += rect.left + rect.width / 2 - bounds.left - canvas.clientWidth / 2;
        canvas.scrollTop += rect.top + rect.height / 2 - bounds.top - canvas.clientHeight / 2;
    }

    function locate(id, focus) {
        const node = nodes.get(id);
        chart.querySelector('.is-located')?.classList.remove('is-located');
        if (locator.tomselect) locator.tomselect.setValue(node ? id : '', true);
        else locator.value = node ? id : '';
        if (!node) {
            refresh();
            center(buttons[0]);
            return;
        }
        for (const [button, group] of groups) {
            if (group.hidden && group.contains(node)) toggle(button, true);
        }
        refresh();
        const card = node.querySelector('.org-chart-card');
        card.classList.add('is-located');
        center(card);
        if (focus) card.focus({preventScroll: true});
    }

    function select(id) {
        locate(id, true);
        replace(location.href, {...history.state, orgChoice: id});
    }
    locator.addEventListener('change', () => select(locator.value));
    mine.hidden = !home;
    if (home) mine.addEventListener('click', () => select(home.dataset.orgId));
    chart.addEventListener('click', event => {
        const node = event.target.closest('a')?.closest('[data-org-id]');
        if (node && !event.metaKey && !event.ctrlKey && !event.shiftKey && !event.altKey) {
            replace(location.href, {...history.state, orgChoice: node.dataset.orgId});
        }
    });

    // 本地切换只改变 view，列表中的筛选、分页、输入与展开状态原样保留。
    function base(url) {
        const address = new URL(url);
        address.searchParams.delete('view');
        address.hash = '';
        return address;
    }
    const source = base(location.href);
    const links = views.querySelectorAll('[data-org-view]');
    function display(address) {
        const diagram = address.searchParams.get('view') === 'chart';
        chart.hidden = !diagram;
        list.hidden = diagram;
        for (const link of links) {
            const active = (link.dataset.orgView === 'chart') === diagram;
            link.classList.toggle('active', active);
            if (active) link.setAttribute('aria-current', 'page');
            else link.removeAttribute('aria-current');
        }
        if (diagram) locate(history.state?.orgChoice ?? address.searchParams.get('dept'), false);
    }
    for (const link of links) {
        const url = new URL(source);
        if (link.dataset.orgView === 'chart') url.searchParams.set('view', 'chart');
        link.href = url.href;
        link.addEventListener('click', event => {
            if (event.defaultPrevented || event.button || event.ctrlKey || event.metaKey || event.altKey || event.shiftKey) return;
            event.preventDefault();
            if (link.classList.contains('active')) return;
            push(url, {orgChoice: history.state?.orgChoice});
            display(url);
        });
    }
    onPop(url => {
        if (base(url).href !== source.href) return false;
        display(url);
        return true;
    });
    views.hidden = false;
    display(new URL(location.href));
});
