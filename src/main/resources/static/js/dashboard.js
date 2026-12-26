FlowPage.register('dashboard', ({signal, cleanup, replace, navigate}) => {
    // 跨天的日程按可见日期展示，切换日期仅影响本区和新建入口。
    function showDay(root, date) {
        const days = [...root.querySelectorAll('[data-date]')];
        if (!days.some(a => a.dataset.date === date)) date = '';
        root.dataset.selected = date;
        for (const day of days) {
            if (day.dataset.date === date) day.setAttribute('aria-current', 'date');
            else day.removeAttribute('aria-current');
        }
        root.querySelectorAll('[data-agenda]').forEach(el => {
            el.hidden = el.dataset.agenda !== date;
        });
        root.querySelectorAll('[data-calendar], .agenda-actions a').forEach(link => {
            const target = new URL(link.href);
            if (date) target.searchParams.set('date', date);
            else target.searchParams.delete('date');
            link.href = target.pathname + target.search;
        });
    }

    function syncDashboard() {
        const agenda = document.querySelector('.agenda');
        if (agenda) showDay(agenda, agenda.dataset.selected || '');
        const panel = document.querySelector('.awaiting');
        if (!panel) return;
        const url = new URL(location.href);
        const kind = panel.dataset.kind;
        if (kind === 'all') url.searchParams.delete('queueKind');
        else url.searchParams.set('queueKind', kind);
        if (url.href !== location.href) replace(url);
        const active = panel.querySelector('.desk-filters [aria-current]');
        if (active) active.parentNode.scrollLeft = active.offsetLeft - active.parentNode.offsetLeft - 20;
    }

    let pending;
    cleanup(() => pending?.abort());
    async function switchQueue(link) {
        const panel = link.closest('.awaiting');
        pending?.abort();
        const request = pending = new AbortController();
        panel.setAttribute('aria-busy', 'true');
        try {
            const endpoint = new URL(link.href);
            endpoint.pathname += '/queue';
            const response = await fetch(endpoint, {signal: request.signal, cache: 'no-store'});
            if (!response.ok || response.redirected) throw new Error();
            const doc = new DOMParser().parseFromString(await response.text(), 'text/html');
            const next = doc.querySelector('.awaiting');
            if (!next) throw new Error();
            if (!panel.isConnected || pending !== request) return;
            if (panel.dataset.actor !== next.dataset.actor) return location.reload();
            const restoreFocus = panel.contains(document.activeElement);
            panel.replaceWith(next);
            document.dispatchEvent(new Event('queueupdated'));
            if (restoreFocus) {
                (next.querySelector('[aria-current]') || next.querySelector('.panel-link')).focus({preventScroll: true});
            }
        } catch (error) {
            if (!request.signal.aborted && panel.isConnected) navigate(link.href);
        } finally {
            if (pending === request) panel.removeAttribute('aria-busy');
        }
    }

    document.addEventListener('click', event => {
        if (event.defaultPrevented || event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
        const link = event.target.closest('.desk-filters a');
        if (link) {
            event.preventDefault();
            switchQueue(link);
            return;
        }
        const day = event.target.closest('.week-strip a');
        if (day) {
            event.preventDefault();
            showDay(day.closest('.agenda'), day.dataset.date);
        }
        const back = event.target.closest('[data-week]');
        if (back) {
            const root = back.closest('.agenda');
            root.querySelector('[aria-current]')?.focus({preventScroll: true});
            showDay(root, '');
        }
    }, {signal});
    document.addEventListener('queueupdated', syncDashboard, {signal});
    syncDashboard();
});
