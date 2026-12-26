'use strict';
FlowPage.register('notice-reader', ({signal, cleanup, navigate, beforeLeave}) => {
    const dialog = document.getElementById('noticeReader');
    if (!dialog?.showModal) return;
    const actor = document.getElementById('sidebar')?.dataset.actor;
    const content = dialog.querySelector('.reader-content');
    const close = dialog.querySelector('[data-close-reader]');
    const progress = document.createElement('button');
    progress.type = 'button';
    progress.className = 'reader-jump';
    progress.textContent = '接收进度';
    progress.hidden = true;
    close.before(progress);

    const status = document.createElement('div');
    status.className = 'reader-status';
    status.setAttribute('role', 'status');
    content.before(status);

    const detail = /^\/bulletins\/\d+$/;
    let current;
    let request;
    let draft = '';
    let posting = false;
    let refreshing = false;
    let opener;
    let queued;
    cleanup(() => request?.abort());
    beforeLeave(() => !posting);

    function jumpToProgress() {
        const section = content.querySelector('#progress');
        if (!section) return;
        section.tabIndex = -1;
        section.focus({preventScroll: true});
        section.scrollIntoView({block: 'start', behavior: 'instant'});
    }

    function problem(message, retry) {
        content.replaceChildren();
        progress.hidden = true;
        status.textContent = message;
        status.className = 'reader-status failed';
        const button = document.createElement('button');
        button.type = 'button';
        button.textContent = retry ? '重新读取' : '刷新消息列表';
        button.onclick = () => retry ? load(current) : dialog.close();
        status.append(button);
        button.focus();
    }

    // 打开原文会登记阅读。先检查其他标签页是否切换了账号，再核对详情页身份。
    async function sameSession(signal) {
        const response = await fetch('/api/notifications/unread-count', {
            cache: 'no-store', signal, headers: {Accept: 'application/json'}
        });
        if (response.status >= 500) throw new Error();
        return !!actor && response.ok && !response.redirected && String((await response.json()).actor) === actor;
    }

    async function load(url, form) {
        if (request) return;
        const controller = new AbortController();
        const {signal} = controller;
        request = controller;
        const timeout = setTimeout(() => controller.abort(), 15000);
        close.disabled = posting = !!form;
        const browsing = url.hash === '#progress';
        const reason = content.querySelector('#reason');
        if (reason) draft = reason.value;
        content.setAttribute('aria-busy', 'true');
        content.inert = true;
        progress.disabled = true;
        status.className = 'reader-status';
        status.textContent = form ? '正在提交…' : browsing ? '正在更新接收进度…' : '正在读取原文…';
        try {
            const same = await sameSession(signal);
            signal.throwIfAborted();
            if (!same) {
                return problem('登录状态已变化，请刷新消息列表。');
            }
            const options = {signal, cache: 'no-store', mode: 'same-origin'};
            if (form) {
                options.method = 'POST';
                options.body = new URLSearchParams(new FormData(form));
            }
            const response = await fetch(url, options);
            signal.throwIfAborted();
            const result = new URL(response.url);
            if (result.pathname === '/login') return problem('登录已过期，请刷新后重新登录。');
            if (response.status >= 500) throw new Error();
            if (!response.ok) return problem('无法查看此内容，可能已撤回或访问权限已变更。');
            const page = new DOMParser().parseFromString(await response.text(), 'text/html');
            if (!dialog.open) return;
            signal.throwIfAborted();
            if (page.getElementById('sidebar')?.dataset.actor !== actor) {
                return problem('登录状态已变化，请刷新消息列表。');
            }
            const error = page.querySelector('.flash-error span')?.textContent;
            const grid = page.querySelector('.bulletin-grid');
            if (!grid?.querySelector('.bulletin-article') || !detail.test(result.pathname)
                    || (detail.test(current.pathname) && current.pathname !== result.pathname)) {
                return problem(error || '原文已撤回或无法查看，请刷新消息列表。');
            }
            current = result;
            content.replaceChildren(grid);
            progress.hidden = !grid.querySelector('#progress');
            status.className = error ? 'reader-status failed' : 'reader-status done';
            status.textContent = error || page.querySelector('.flash-success span')?.textContent || '';
            if (draft && grid.querySelector('#reason')) {
                grid.querySelector('#reason').value = draft;
                grid.querySelector('.bulletin-withdraw').open = true;
            }
            content.inert = false;
            if (browsing || (form && error)) jumpToProgress();
            else {
                content.scrollTop = 0;
                close.focus({preventScroll: true});
            }
        } catch {
            // 提交后网络中断时只重读权威状态，避免自动重发签收或撤回。
            if (dialog.isConnected && dialog.open) problem(form ? '无法确认提交结果，请重新读取原文核对。' : '暂时无法读取，请检查网络后重试。', true);
        } finally {
            clearTimeout(timeout);
            request = null;
            close.disabled = posting = false;
            content.removeAttribute('aria-busy');
            content.inert = false;
            progress.disabled = false;
        }
    }

    document.addEventListener('click', event => {
        if (event.defaultPrevented || event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
        const link = event.target.closest('a[data-notice], #noticeReader #progress a');
        if (!link) return;
        const url = new URL(link.href);
        if (url.origin !== location.origin) return;
        if (dialog.contains(link)) {
            if (url.pathname !== current?.pathname) return;
        } else {
            if (!detail.test(url.pathname) && !/^\/notifications\/\d+\/open$/.test(url.pathname)) return;
            if (refreshing) {
                event.preventDefault();
                queued = link.href;
                return;
            }
            opener = link.href;
            current = url;
            draft = '';
            content.replaceChildren();
            progress.hidden = true;
            dialog.showModal();
        }
        event.preventDefault();
        load(url);
    }, {signal});

    // components.js 首次提交时拦截并询问，确认后才通过 requestSubmit 进入这里。
    document.addEventListener('submit', event => {
        const form = event.target;
        if (!dialog.contains(form) || event.defaultPrevented) return;
        event.preventDefault();
        const url = new URL(form.action);
        if (url.origin !== location.origin || !['/sign', '/withdraw'].some(path => current.pathname + path === url.pathname)) return;
        load(url, form);
    }, {signal});

    progress.addEventListener('click', jumpToProgress);
    close.addEventListener('click', () => dialog.close());
    dialog.addEventListener('cancel', event => {
        if (posting) event.preventDefault();
    });
    dialog.addEventListener('click', event => {
        if (!posting && event.target === dialog && event.clientX < dialog.getBoundingClientRect().left) dialog.close();
    });
    dialog.addEventListener('close', async () => {
        if (dialog.open || refreshing) return;
        request?.abort();
        refreshing = true;
        // 阅读、签收、撤回都可能影响分页、待办和角标，仅按当前筛选条件重取主内容。
        const selected = new Set([...document.querySelectorAll('[form=mailBatch]:checked')].map(box => box.value));
        const agenda = document.querySelector('.agenda')?.dataset.selected;
        const updated = await navigate(location.href, {replace: true, preserveScroll: true});
        refreshing = false;
        if (document.getElementById('sidebar')?.dataset.actor !== actor) return;
        if (updated) {
            for (const box of document.querySelectorAll('[form=mailBatch]')) {
                if (selected.has(box.value)) box.checked = true;
            }
            document.querySelector('[form=mailBatch]:checked')?.dispatchEvent(new Event('change'));
            const panel = document.querySelector('.agenda');
            if (panel && agenda !== undefined) {
                panel.dataset.selected = agenda;
                document.dispatchEvent(new Event('queueupdated'));
            }
        } else if (signal.aborted) return;
        // 慢网下在列表更新期间点击了另一篇时，在新列表中定位该项再打开。
        const link = [...document.querySelectorAll('main a[data-notice]')].find(a => a.href === (queued || opener));
        link?.focus({preventScroll: true});
        if (queued) {
            queued = null;
            link?.click();
        }
    }, {signal});
});
