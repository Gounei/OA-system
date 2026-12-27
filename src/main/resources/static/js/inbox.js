// 宽屏只加载当前审批任务的单据片段。无脚本或窄屏时，列表链接仍可直接打开单据。
'use strict';
FlowPage.register('inbox', ({signal, cleanup, context, replace, navigate, beforeLeave}) => {
    const inbox = document.querySelector('.inbox');
    // 连续审批只在同一账号、同一次页面切换中传递草稿，不能写入历史记录或本地存储。
    const saved = context.queue;
    let restored = saved && saved.actor === document.getElementById('sidebar')?.dataset.actor ? saved : null;
    if (restored) FlowUI.notify(restored.message);
    if (!inbox) return;

    const desktop = matchMedia('(min-width: 1024px)');
    const list = inbox.querySelector('.task-items');
    const links = Array.from(list.querySelectorAll('.task-link'));
    const reader = inbox.querySelector('.reader');
    const body = reader.querySelector('.reader-body');
    const tools = reader.querySelector('.reader-tools');
    const status = reader.querySelector('.reader-status');
    const open = reader.querySelector('[data-open-detail]');
    const jump = reader.querySelector('.reader-jump');
    function updateJump() {
        jump.disabled = body.scrollHeight <= body.clientHeight;
        const timeline = body.querySelector('[data-timeline]');
        const atEnd = body.scrollHeight - body.scrollTop - body.clientHeight < 3 ||
            (timeline && timeline.getBoundingClientRect().top <= body.getBoundingClientRect().top + 58);
        if (jump.classList.contains('at-end') !== atEnd) {
            jump.classList.toggle('at-end', atEnd);
            jump.textContent = atEnd ? '回到顶部' : '审批进度';
        }
    }
    jump.addEventListener('click', () => {
        const atEnd = jump.classList.contains('at-end');
        const timeline = body.querySelector('[data-timeline]');
        if (atEnd || !timeline) body.scrollTop = 0;
        else body.scrollTop += timeline.getBoundingClientRect().top - body.getBoundingClientRect().top - 56;
    });
    body.addEventListener('scroll', updateJump, { passive: true });
    const observer = new ResizeObserver(updateJump);
    observer.observe(body);
    cleanup(() => observer.disconnect());
    const requested = new URL(location.href).searchParams.get('selected');
    if (requested && !links.some(item => item.dataset.id === requested)) {
        const notice = document.createElement('p');
        notice.className = 'flash flash-error';
        notice.role = 'alert';
        notice.textContent = '所选申请不在本页，请在左侧重新选择。';
        inbox.before(notice);
        return;
    }
    const drafts = restored?.drafts || new Map();
    let selected = links.find(item => item.dataset.id === requested) || links[0];
    let request;
    let sending = false;
    let posting = false;
    cleanup(() => request?.abort());
    beforeLeave(() => !posting);

    function say(message) {
        status.hidden = !message;
        status.textContent = message;
    }

    async function preview(link, signal) {
        let fragment = inbox.querySelector('template[data-next-preview]');
        if (fragment) {
            fragment.remove();
        } else {
            fragment = document.createElement('template');
            const response = await fetch(link.dataset.preview, { cache: 'no-store', signal });
            signal.throwIfAborted();
            if (response.redirected && new URL(response.url).pathname === '/login') {
                location.assign('/login');
                throw new Error('请重新登录');
            }
            if (!response.ok || response.redirected || !response.headers.get('content-type')?.includes('text/html')) {
                throw new Error('待办不可用');
            }
            fragment.innerHTML = await response.text();
        }
        const panel = fragment.content.firstElementChild;
        if (!panel?.matches('[data-approval-preview]') || panel.dataset.actor !== inbox.dataset.actor ||
                panel.dataset.id !== link.dataset.id || panel.dataset.task !== link.dataset.task) {
            throw new Error('待办已变更');
        }
        return panel;
    }

    async function show(link) {
        if (sending) return;
        request?.abort();
        request = new AbortController();
        const { signal } = request;
        selected.removeAttribute('aria-current');
        selected = link;
        selected.setAttribute('aria-current', 'true');
        const collaborate = reader.querySelector('[data-collaborate]');
        collaborate.hidden = true;
        open.href = link.href;
        jump.disabled = true;
        // 快速切换时原预览与新预览原子交替。等待期间禁止操作上一单。
        body.inert = tools.inert = true;
        reader.setAttribute('aria-busy', 'true');
        function clearPreview(message) {
            if (signal.aborted) return;
            body.replaceChildren();
            tools.replaceChildren();
            say(message);
        }
        const loading = setTimeout(() => clearPreview('正在读取申请…'), 150);
        try {
            const panel = await preview(link, signal);
            if (signal.aborted || selected !== link) return;
            const detail = panel.querySelector('[data-document]');
            const form = panel.querySelector('[data-decision-form]');
            if (!detail || form?.elements.applicationId?.value !== link.dataset.id) throw new Error('单据不可用');
            collaborate.href = link.href + '#collaboration';
            collaborate.textContent = panel.dataset.signer === 'true' ? '加签 / 抄送' : '抄送';
            collaborate.hidden = false;
            body.replaceChildren(detail);
            body.scrollTop = 0;
            // 保留后端渲染的操作地址和 CSRF 字段。意见草稿只存在当前页面内。
            const comment = form.elements.comment;
            comment.value = drafts.get(link.dataset.task) || '';
            comment.addEventListener('input', () => drafts.set(link.dataset.task, comment.value));
            form.addEventListener('submit', decide);
            tools.replaceChildren(form);
            document.dispatchEvent(new Event('approvalpreview'));
            say('');
            updateJump();
        } catch (error) {
            clearPreview('暂时无法读取详情，请点击右上角查看完整单据。');
        } finally {
            clearTimeout(loading);
            if (!signal.aborted) {
                body.inert = tools.inert = false;
                reader.removeAttribute('aria-busy');
            }
        }
    }

    async function decide(event) {
        if (event.defaultPrevented) return;
        event.preventDefault();
        if (sending || tools.inert || !event.submitter) return;
        const form = event.currentTarget;
        const data = new FormData(form);
        data.set('decision', event.submitter.value);
        sending = posting = true;
        form.querySelectorAll('textarea,button').forEach(el => el.disabled = true);
        say('正在提交审批…');
        let nextQueue;
        try {
            const target = new URL(form.action);
            target.searchParams.set('inline', 'true');
            const response = await fetch(target, {
                method: 'POST', body: data, headers: { Accept: 'application/json' },
                signal: AbortSignal.any([signal, AbortSignal.timeout(30000)])
            });
            if (signal.aborted) return;
            if (response.redirected && new URL(response.url).pathname === '/login') {
                location.assign('/login');
                return;
            }
            const result = await response.json();
            if (signal.aborted) return;
            if (String(result.applicationId) !== selected.dataset.id || String(result.taskId) !== selected.dataset.task) {
                throw new Error('审批响应与当前单据不符');
            }
            if (response.status === 409 && result.next === 'stay') {
                form.querySelectorAll('textarea,button').forEach(el => el.disabled = false);
                say(result.message);
                sending = false;
                form.elements.comment.focus();
                return;
            }
            if (!response.ok || result.next !== 'advance') throw new Error('未获取审批结果');
            const message = result.message;
            const index = links.indexOf(selected);
            const next = links[index + 1] || links[index - 1];
            const prevPage = links.length === 1 && inbox.dataset.hasNext === 'false';
            const page = Math.max(0, Number(inbox.dataset.page) - Number(prevPage));
            const url = new URL('/approvals', location.origin);
            const previous = new URL(location.href);
            for (const key of ['keyword', 'source', 'queueKind', 'kind', 'todoPage', 'q', 'focus', 'sort']) {
                if (previous.searchParams.has(key)) url.searchParams.set(key, previous.searchParams.get(key));
            }
            if (page) url.searchParams.set('page', page);
            if (next) url.searchParams.set('selected', next.dataset.id);
            say(message);
            nextQueue = url;
            posting = false;
            drafts.delete(selected.dataset.task);
            const queue = { actor: inbox.dataset.actor, message, top: list.scrollTop, drafts };
            if (await navigate(url, {replace: true, preserveScroll: true, context: {queue}})) return;
        } catch {
            // 只提供 GET 复核入口，网络中断后不重发决定。
        } finally {
            posting = false;
        }
        if (!signal.aborted) {
            say(nextQueue ? '审批已提交，暂时无法读取下一项。' : '未能确认处理结果，请核对待办。');
            const retry = document.createElement('a');
            retry.className = 'panel-link';
            retry.href = nextQueue || location.href;
            retry.textContent = '刷新待办';
            status.append(retry);
        }
    }

    list.addEventListener('click', event => {
        const link = event.target.closest('.task-link');
        if (!link || !desktop.matches || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
        event.preventDefault();
        if (sending || (link === selected && tools.querySelector('button:enabled'))) return;
        const url = new URL(location.href);
        url.searchParams.set('selected', link.dataset.id);
        replace(url);
        show(link);
    });

    function layout() {
        reader.hidden = !desktop.matches;
        if (!desktop.matches) return;
        if (!sending && !tools.childElementCount) show(selected);
        if (restored) {
            list.scrollTop = restored.top;
            restored = null;
        }
        selected.scrollIntoView({block: 'nearest', behavior: 'instant'});
    }
    desktop.addEventListener('change', layout, {signal});
    layout();
});
