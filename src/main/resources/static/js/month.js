(() => {
    let pending;
    async function selectDay(link) {
        pending?.abort();
        const request = pending = new AbortController();
        const layout = link.closest('.month-layout');
        const header = document.querySelector('.calendar-head');
        const agenda = layout.querySelector('.day-agenda');
        layout.setAttribute('aria-busy', 'true');
        // 日期切换期间，避免用上一天的日期发起日程或申请。
        header.inert = agenda.inert = true;
        try {
            const response = await fetch(link.href, {signal: request.signal, cache: 'no-store'});
            if (!response.ok || response.redirected) throw new Error();
            const doc = new DOMParser().parseFromString(await response.text(), 'text/html');
            const selected = doc.querySelector('.day[aria-current]');
            const next = doc.querySelector('.month-layout');
            const head = doc.querySelector('.calendar-head');
            if (!next || !head || selected?.dataset.date !== link.dataset.date ||
                doc.getElementById('sidebar')?.dataset.actor !== document.getElementById('sidebar')?.dataset.actor) {
                throw new Error();
            }
            if (pending !== request) return;
            history.replaceState(history.state, '', link.href);
            const focused = layout.contains(document.activeElement);
            header.replaceWith(head);
            layout.replaceWith(next);
            if (focused) selected.focus({preventScroll: true});
            if (matchMedia('(max-width: 900px)').matches) {
                next.querySelector('.day-agenda h2').scrollIntoView({block: 'nearest'});
            }
        } catch (error) {
            if (!request.signal.aborted) location.assign(link.href);
        } finally {
            if (pending === request) {
                layout.removeAttribute('aria-busy');
                header.inert = agenda.inert = false;
                pending = null;
            }
        }
    }

    document.addEventListener('click', event => {
        const picker = document.querySelector('.month-switch');
        if (!picker.contains(event.target)) picker.open = false;
        if (event.defaultPrevented || event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
        const day = event.target.closest('.month .day:not(.other)');
        if (!day) return;
        event.preventDefault();
        selectDay(day);
    });
    document.addEventListener('keydown', event => {
        const picker = document.querySelector('.month-switch');
        if (event.key === 'Escape' && picker.open) {
            picker.open = false;
            picker.querySelector('summary').focus();
        }
    });
})();
