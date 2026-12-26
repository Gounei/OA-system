(() => {
    const filter = document.querySelector('#filterApps');
    const tabs = document.querySelector('.catalog-filters');
    tabs.hidden = false;
    tabs.addEventListener('click', event => {
        const tab = event.target.closest('button');
        if (!tab) return;
        tabs.querySelector('[aria-pressed="true"]').setAttribute('aria-pressed', 'false');
        tab.setAttribute('aria-pressed', 'true');
        update();
    });
    function update() {
        const selected = tabs.querySelector('[aria-pressed="true"]').dataset.group;
        const term = filter.value.trim().toLowerCase();
        for (const group of document.querySelectorAll('.app-group')) {
            for (const item of group.querySelectorAll('.app-item')) {
                item.hidden = !(group.dataset.category + item.textContent).toLowerCase().includes(term);
            }
            group.hidden = (selected && group.dataset.category !== selected) || !group.querySelector('.app-item:not([hidden])');
        }
        document.querySelector('.filter-empty').hidden = !!document.querySelector('.app-group:not([hidden])');
    }
    filter.addEventListener('input', update);
    window.addEventListener('pageshow', update);
    // 保留筛选和键盘焦点，服务端返回的最新清单是唯一可信结果。
    const directory = document.querySelector('.app-directory');
    let submitting = false;
    directory.addEventListener('submit', async event => {
        event.preventDefault();
        if (submitting) return;
        submitting = true;
        const form = event.target;
        const path = form.elements.path.value;
        try {
            const response = await fetch(form.action, { method: 'POST', body: new FormData(form) });
            const doc = new DOMParser().parseFromString(await response.text(), 'text/html');
            const next = doc.querySelector('.app-directory');
            if (!response.ok || !next) {
                location.assign(response.redirected ? response.url : '/apps');
                return;
            }
            directory.replaceChildren(...next.childNodes);
            document.querySelector('.app-favorites').replaceWith(doc.querySelector('.app-favorites'));
            document.querySelector('.catalog-page main .flash')?.remove();
            const error = doc.querySelector('.flash-error');
            if (error) document.querySelector('.catalog-page main').prepend(error);
            update();
            const current = [...directory.querySelectorAll('form')].find(f => f.elements.path.value === path);
            current?.querySelector('button').focus({preventScroll: true});
        } catch {
            location.reload();
        } finally {
            submitting = false;
        }
    });
})();
