FlowPage.register('month', ({signal, cleanup, replace, navigate}) => {
    let pending;
    cleanup(() => pending?.abort());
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
            const endpoint = new URL(link.href);
            endpoint.pathname += '/day';
            const response = await fetch(endpoint, {signal: request.signal, cache: 'no-store'});
            if (!response.ok || response.redirected) throw new Error();
            const doc = new DOMParser().parseFromString(await response.text(), 'text/html');
            const next = doc.querySelector('.day-agenda');
            if (!next || next.dataset.date !== link.dataset.date || next.dataset.actor !== agenda.dataset.actor) {
                throw new Error();
            }
            if (pending !== request) return;
            replace(link.href);
            const previous = layout.querySelector('.day[aria-current]');
            previous?.removeAttribute('aria-current');
            previous?.classList.remove('selected');
            link.classList.add('selected');
            link.setAttribute('aria-current', 'date');
            // 只更新依赖所选日期的链接。月末、闰年时按目标月的最后一天截断。
            const [, , day] = next.dataset.date.split('-').map(Number);
            for (const anchor of header.querySelectorAll('a[href*="date="]')) {
                const url = new URL(anchor.href);
                const prior = url.searchParams.get('date');
                const [y, m] = prior.split('-').map(Number);
                const target = anchor.closest('.month-options > a') ? 1 : Math.min(day, new Date(y, m, 0).getDate());
                url.searchParams.set('date', prior.slice(0, 8) + String(target).padStart(2, '0'));
                anchor.href = url;
            }
            agenda.replaceWith(next);
            if (matchMedia('(max-width: 900px)').matches) {
                next.querySelector('h2').scrollIntoView({block: 'nearest'});
            }
        } catch (error) {
            if (!request.signal.aborted) navigate(link.href);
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
    }, {signal});
    document.addEventListener('keydown', event => {
        const picker = document.querySelector('.month-switch');
        if (event.key === 'Escape' && picker.open) {
            picker.open = false;
            picker.querySelector('summary').focus();
        }
    }, {signal});
});
