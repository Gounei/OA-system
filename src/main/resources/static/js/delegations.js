// 新安排和历史记录各自提交。撤销、翻页都只替换记录区，不触碰正在编辑的表单。
(() => {
    'use strict';
    const form = document.querySelector('.delegation-form form');
    let log = document.querySelector('[data-delegation-history]');
    let pending = false;

    if (form) {
        const values = () => new URLSearchParams(new FormData(form)).toString();
        const initial = values();
        let saving = false;
        form.addEventListener('submit', event => { saving = !event.defaultPrevented; });
        window.addEventListener('pageshow', () => { saving = false; });
        window.addEventListener('beforeunload', event => {
            if (saving || initial === values()) return;
            event.preventDefault();
            event.returnValue = true;
        });
    }

    async function refresh(href, post) {
        if (pending) return;
        pending = true;
        log.setAttribute('aria-busy', 'true');
        try {
            const target = new URL(href);
            target.searchParams.set('partial', 'history');
            const options = post ? { method: 'POST', body: new FormData(post) } : {};
            const response = await fetch(target, { cache: 'no-store', ...options });
            if (!response.ok || response.redirected) throw new Error();
            const fragment = document.createElement('template');
            fragment.innerHTML = await response.text();
            const next = fragment.content.firstElementChild;
            if (!next?.matches('[data-delegation-history]')) throw new Error();
            log.replaceWith(next);
            log = next;
            if (!post) history.replaceState(null, '', href);
            if (log.dataset.revoked) FlowUI.notify(log.dataset.revoked);
            log.focus({ preventScroll: !!post });
        } catch {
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
    });

    // 公共确认框确认之后才会再次触发 submit。
    document.addEventListener('submit', event => {
        if (event.defaultPrevented || !log.contains(event.target)) return;
        event.preventDefault();
        refresh(event.target.action, event.target);
    });
})();
