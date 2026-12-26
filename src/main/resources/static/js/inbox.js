// 在宽屏复用独立单据页。无脚本或窄屏时，列表链接仍可直接打开单据。
(() => {
    'use strict';
    const inbox = document.querySelector('.inbox');
    const returnKey = 'flowoa.queue.return';
    let restored;
    try {
        restored = JSON.parse(sessionStorage.getItem(returnKey));
        sessionStorage.removeItem(returnKey);
    } catch { /* 禁用存储时不恢复滚动位置。 */ }
    if (restored && Date.now() - restored.time < 30000) {
        FlowUI.notify(restored.message);
    }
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
        const timeline = body.querySelector('.timeline');
        const atEnd = body.scrollHeight - body.scrollTop - body.clientHeight < 3 ||
            (timeline && timeline.getBoundingClientRect().top <= body.getBoundingClientRect().top + 58);
        if (jump.classList.contains('at-end') !== atEnd) {
            jump.classList.toggle('at-end', atEnd);
            jump.textContent = atEnd ? '回到顶部' : '审批进度';
        }
    }
    jump.addEventListener('click', () => {
        const atEnd = jump.classList.contains('at-end');
        const timeline = body.querySelector('.timeline');
        if (atEnd || !timeline) body.scrollTop = 0;
        else body.scrollTop += timeline.getBoundingClientRect().top - body.getBoundingClientRect().top - 56;
    });
    body.addEventListener('scroll', updateJump, { passive: true });
    new ResizeObserver(updateJump).observe(body);
    const requested = new URL(location.href).searchParams.get('selected');
    if (requested && !links.some(item => item.dataset.id === requested)) {
        const notice = document.createElement('p');
        notice.className = 'flash flash-error';
        notice.role = 'alert';
        notice.textContent = '所选申请不在本页，请在左侧重新选择。';
        inbox.before(notice);
        return;
    }
    const drafts = new Map();
    let selected = links.find(item => item.dataset.id === requested) || links[0];
    let request;
    let sending = false;

    function say(message) {
        status.hidden = !message;
        status.textContent = message;
    }

    async function getPage(url, options) {
        const response = await fetch(url, { cache: 'no-store', ...options });
        if (!response.ok || !response.headers.get('content-type')?.includes('text/html')) {
            throw new Error('单据读取失败');
        }
        const doc = new DOMParser().parseFromString(await response.text(), 'text/html');
        if (doc.querySelector('#loginForm')) {
            location.assign('/login');
            throw new Error('请重新登录');
        }
        return doc;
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
        body.replaceChildren();
        tools.replaceChildren();
        say('正在读取申请…');
        try {
            const doc = await getPage(link.href, { signal });
            if (signal.aborted) return;
            const detail = doc.querySelector('.detail-content');
            if (doc.getElementById('collaboration')) {
                collaborate.href = link.href + '#collaboration';
                collaborate.textContent = doc.getElementById('signerForm') ? '加签 / 抄送' : '抄送';
                collaborate.hidden = false;
            }
            if (!detail) throw new Error('单据不可用');
            body.append(detail);
            body.scrollTop = 0;
            const form = doc.querySelector('[data-decision-form]');
            if (!form) {
                say('这份申请已无需您处理，请刷新待办。');
                return;
            }
            // 保留后端渲染的操作地址和 CSRF 字段。意见草稿只存在当前页面内。
            const comment = form.elements.comment;
            comment.value = drafts.get(link.dataset.id) || '';
            comment.placeholder = '填写审批意见，退回或驳回时必填';
            comment.addEventListener('input', () => drafts.set(link.dataset.id, comment.value));
            form.addEventListener('submit', decide);
            tools.append(form);
            say('');
            updateJump();
        } catch (error) {
            if (!signal.aborted) say('暂时无法读取详情，请点击右上角查看完整单据。');
        }
    }

    async function decide(event) {
        event.preventDefault();
        if (sending || !event.submitter) return;
        const form = event.currentTarget;
        const data = new FormData(form);
        data.set('decision', event.submitter.value);
        sending = true;
        form.querySelectorAll('textarea,button').forEach(el => el.disabled = true);
        say('正在提交审批…');
        try {
            const result = await getPage(form.action, { method: 'POST', body: data });
            const success = result.querySelector('.flash-success');
            if (!success) {
                form.querySelectorAll('textarea,button').forEach(el => el.disabled = false);
                say(result.querySelector('.flash-error')?.textContent.trim() || '请刷新待办核对单据状态。');
                sending = false;
                return;
            }
            const message = success.textContent.trim();
            const index = links.indexOf(selected);
            const next = links[index + 1] || links[index - 1];
            const prevPage = links.length === 1 && inbox.dataset.hasNext === 'false';
            const page = Math.max(0, Number(inbox.dataset.page) - Number(prevPage));
            const url = new URL('/approvals', location.origin);
            const keyword = new URL(location.href).searchParams.get('keyword');
            if (keyword) url.searchParams.set('keyword', keyword);
            if (page) url.searchParams.set('page', page);
            if (next) url.searchParams.set('selected', next.dataset.id);
            say(message);
            try {
                sessionStorage.setItem(returnKey, JSON.stringify({ message, top: list.scrollTop, time: Date.now() }));
            } catch { /* 队列会从下一笔继续。 */ }
            location.replace(url);
        } catch {
            // 网络异常时无法确认服务端是否已处理，禁止重复提交当前表单。
            say('未能确认处理结果，请刷新待办核对。');
            sending = false;
        }
    }

    list.addEventListener('click', event => {
        const link = event.target.closest('.task-link');
        if (!link || !desktop.matches || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
        event.preventDefault();
        if (sending || (link === selected && tools.querySelector('button:enabled'))) return;
        const url = new URL(location.href);
        url.searchParams.set('selected', link.dataset.id);
        history.replaceState(null, '', url);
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
    desktop.addEventListener('change', layout);
    layout();
})();
