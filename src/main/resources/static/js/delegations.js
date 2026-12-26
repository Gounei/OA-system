'use strict';
// 新安排和历史记录各自提交。撤销、翻页都只替换记录区，不触碰正在编辑的表单。
FlowPage.register('delegations', ({signal, cleanup, beforeLeave, replace, navigate}) => {

    for (const field of document.querySelectorAll('[data-delegation-time]')) {
        if (window.IMask) IMask(field, { mask: '00:00', overwrite: true, prepare: v => v.normalize('NFKC') });
        field.addEventListener('input', () => {
            field.setCustomValidity(!field.value || /^([01]\d|2[0-3]):[0-5]\d$/.test(field.value)
                ? '' : '请输入有效时间，例如 09:30');
        });
    }
    const period = document.querySelector('.delegation-form .request-period');
    if (period) {
        const {startDate, startTime, endDate, endTime} = period.closest('form').elements;
        const immediate = document.getElementById('immediateHint');
        let effectTimer;
        cleanup(() => clearTimeout(effectTimer));
        function refreshEffect() {
            clearTimeout(effectTimer);
            const start = Date.parse(startDate.value + 'T' + startTime.value + ':00+08:00');
            const end = Date.parse(endDate.value + 'T' + endTime.value + ':00+08:00');
            const now = Date.now();
            const valid = [startDate, startTime, endDate, endTime].every(input => input.validity.valid) && start < end;
            immediate.hidden = !valid || !(start <= now && now < end);
            if (valid && now < end) {
                const next = now < start ? start : end;
                effectTimer = setTimeout(refreshEffect, Math.min(next - now, 86400000));
            }
        }
        period.addEventListener('input', refreshEffect);
        period.addEventListener('validitychange', refreshEffect);
        window.addEventListener('pageshow', refreshEffect, {signal});
        refreshEffect();
    }

    const form = document.querySelector('.delegation-form form');
    let log = document.querySelector('[data-delegation-history]');
    let pending = false;

    if (form) {
        const values = () => new URLSearchParams(new FormData(form)).toString();
        const initial = values();
        const discard = form.querySelector('[data-discard]');
        function syncDiscard() { discard.hidden = values() === initial; }
        form.addEventListener('input', syncDiscard);
        form.addEventListener('change', syncDiscard);
        discard.addEventListener('click', () => navigate(location.href,
            {replace: true, preserveScroll: true, context: {discard: true}}));
        beforeLeave(({form: submitting, context}) => {
            if (submitting === form || context?.discard || initial === values()) return true;
            discard.hidden = false;
            discard.focus();
            FlowUI.notify('代理安排尚未保存，可先保存或放弃修改。', true);
            return false;
        });
        window.addEventListener('beforeunload', event => {
            if (initial === values()) return;
            event.preventDefault();
            event.returnValue = true;
        }, {signal});
    }

    async function refresh(href, post) {
        if (pending) return;
        pending = true;
        log.setAttribute('aria-busy', 'true');
        try {
            const target = new URL(href);
            target.searchParams.set('partial', 'history');
            const options = post ? { method: 'POST', body: new FormData(post) } : {};
            const response = await fetch(target, { signal, cache: 'no-store', ...options });
            if (!response.ok || response.redirected) throw new Error();
            const fragment = document.createElement('template');
            fragment.innerHTML = await response.text();
            const next = fragment.content.firstElementChild;
            if (!next?.matches('[data-delegation-history]')) throw new Error();
            if (signal.aborted) return;
            log.replaceWith(next);
            log = next;
            if (!post) replace(href);
            if (log.dataset.revoked) FlowUI.notify(log.dataset.revoked);
            log.focus({ preventScroll: !!post });
        } catch {
            if (signal.aborted) return;
            if (log.querySelector('[data-history-error]')) log.querySelector('[data-history-error]').remove();
            const error = document.createElement('p');
            error.className = 'section-note danger';
            error.role = 'alert';
            error.dataset.historyError = '';
            error.textContent = post ? '暂时无法确认撤销结果，请先保留新安排，再刷新核对记录。'
                : '暂时无法加载代理记录，请重试。';
            log.prepend(error);
        } finally {
            log.removeAttribute('aria-busy');
            pending = false;
        }
    }

    document.addEventListener('click', event => {
        const link = event.target.closest('[data-delegation-history] .pagination a');
        if (!link || event.defaultPrevented || event.ctrlKey || event.metaKey || event.altKey || event.shiftKey) return;
        event.preventDefault();
        refresh(link.href);
    }, {signal});

    // 公共确认框确认之后才会再次触发 submit。
    document.addEventListener('submit', event => {
        if (event.defaultPrevented || !log.contains(event.target)) return;
        event.preventDefault();
        refresh(event.target.action, event.target);
    }, {signal});
});
