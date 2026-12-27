(function () {
    'use strict';

    // 登录页没有工作空间，仅需要密码可见性切换。
    if (typeof FlowPage === 'undefined') {
        initPasswordToggles();
        return;
    }

    FlowPage.register('app', ({signal, cleanup, navigate}) => {
        initSidebar(signal);
        initPasswordToggles();
        initApplicationForm(signal);
        initQueueLinks(signal);
        initRoomDeadline(signal, cleanup);
        initCountPolling(signal, cleanup);
        initSearch(signal, navigate);
        document.getElementById('printRequest')?.addEventListener('click', () => window.print());
    });

    // 申请详情和审批队列使用同一份预约时限。只更新失效的内容，保留已填写的意见。
    function initRoomDeadline(signal, cleanup) {
        if (!document.querySelector('.inbox, [data-room-deadline]')) return;
        let timer;
        function check() {
            clearTimeout(timer);
            const status = document.querySelector('[data-room-deadline]');
            if (!status) return;
            const now = Date.now();
            const end = Number(status.dataset.originalEnd) || Infinity;
            const deadline = Number(status.dataset.roomDeadline);
            if (now >= deadline) {
                const scope = status.closest('.reader, .detail-layout');
                const ended = now >= end;
                status.classList.add('text-danger');
                status.textContent = ended ? '原会议已结束，预约时段已释放' : '预约时间已过，时段已释放';
                scope.querySelectorAll('[data-hold-required], [data-decision-form] [value="approve"]')
                    .forEach(control => control.remove());
                const collaborate = scope.querySelector('[data-collaborate]');
                if (collaborate) collaborate.textContent = '抄送';
                const form = scope.querySelector('[data-decision-form]');
                if (form) {
                    if (ended) form.querySelector('[value="return"]')?.remove();
                    form.elements.comment.placeholder = ended ? '请填写驳回原因' : '请填写退回或驳回原因';
                }
            }
            const next = now < deadline ? deadline : end;
            if (Number.isFinite(next) && now < next) timer = setTimeout(check, Math.min(2147483647, next - now));
        }
        document.addEventListener('approvalpreview', check, {signal});
        document.addEventListener('visibilitychange', check, {signal});
        cleanup(() => clearTimeout(timer));
        check();
    }

    function initSidebar(signal) {
        var toggle = document.getElementById('menuToggle');
        var overlay = document.getElementById('sidebarOverlay');
        if (!toggle) {
            return;
        }
        var compact = window.matchMedia('(max-width: 960px)');
        var sidebar = document.getElementById('sidebar');
        var content = document.querySelector('.main-area');
        var active = sidebar.querySelector('.nav-link.active');
        if (active) {
            active.setAttribute('aria-current', 'page');
        }

        function update(open) {
            content.inert = compact.matches && open;
            document.body.classList.toggle('sidebar-open', compact.matches && open);
            document.body.classList.toggle('sidebar-folded', !compact.matches && !open);
            toggle.setAttribute('aria-expanded', String(open));
        }
        function reset() {
            var expanded = !compact.matches;
            try {
                expanded = expanded && sessionStorage.getItem('flowoa.nav') !== 'folded';
            } catch (error) {
                // 浏览器禁用存储时使用默认布局。
            }
            update(expanded);
        }
        function close() {
            if (document.body.classList.contains('sidebar-open')) {
                update(false);
                toggle.focus();
            }
        }
        reset();
        document.documentElement.classList.remove('sidebar-folded');
        compact.addEventListener('change', reset, {signal});
        toggle.addEventListener('click', function () {
            var open = toggle.getAttribute('aria-expanded') === 'false';
            update(open);
            if (!compact.matches) {
                try {
                    sessionStorage.setItem('flowoa.nav', open ? 'open' : 'folded');
                } catch (error) {
                    // 仍然允许在当前页收起侧栏。
                }
            } else if (open) {
                (active || sidebar.querySelector('a')).focus();
            }
        }, {signal});
        overlay.addEventListener('click', close, {signal});
        document.getElementById('sidebarClose').addEventListener('click', close, {signal});
        document.addEventListener('keydown', function (event) {
            if (event.key === 'Escape' && document.body.classList.contains('sidebar-open')) {
                close();
            }
        }, {signal});
    }

    function initPasswordToggles() {
        document.querySelectorAll('[data-toggle-password]').forEach(function (button) {
            button.addEventListener('click', function () {
                var target = document.getElementById(button.getAttribute('data-toggle-password'));
                if (!target) {
                    return;
                }
                var showing = target.type === 'text';
                target.type = showing ? 'password' : 'text';
                button.setAttribute('aria-label', showing ? '显示密码' : '隐藏密码');
                var use = button.querySelector('use');
                if (use) {
                    use.setAttribute('href', showing ? '/icons.svg#eye' : '/icons.svg#eye-off');
                }
            });
        });
    }

    function initApplicationForm(signal) {
        const form = document.querySelector('.request-page form[data-application]');
        if (!form) return;

        const { title, reason, priority } = form.elements;
        const counter = document.getElementById('reasonCount');
        const priorityTip = document.getElementById('priorityTip');

        function checkLength(field) {
            // 与服务端 String.trim() 一致，仅去除首尾 U+0020 及以下的字符。
            const length = field.value.replace(/^[\x00-\x20]+|[\x00-\x20]+$/g, '').length;
            field.setCustomValidity(field.value && length < field.minLength
                ? '至少填写 ' + field.minLength + ' 个字符，不含首尾空格' : '');
            return length;
        }

        function updateHints() {
            checkLength(title);
            counter.textContent = checkLength(reason) + ' / ' + reason.maxLength;
            priorityTip.hidden = priority.value !== 'URGENT';
        }

        form.addEventListener('input', updateHints);
        window.addEventListener('pageshow', updateHints, {signal});
        updateHints();
    }

    function initQueueLinks(signal) {
        const desktop = window.matchMedia('(min-width: 1024px)');
        function update() {
            document.querySelectorAll('[data-queue]').forEach(link => {
                link.dataset.detail ||= link.href;
                link.href = desktop.matches ? link.dataset.queue : link.dataset.detail;
            });
        }
        desktop.addEventListener('change', update, {signal});
        document.addEventListener('queueupdated', update, {signal});
        update();
    }

    function initSearch(signal, navigate) {
        const desktopSearch = document.getElementById('requestSearch');
        if (!desktopSearch) return;
        if (/Mac|iPhone|iPad/.test(navigator.platform)) {
            document.getElementById('searchKey').textContent = '⌘ K';
        }
        document.addEventListener('keydown', function (event) {
            if (document.body.classList.contains('sidebar-open') || document.querySelector('dialog[open]')) return;
            const search = desktopSearch.offsetWidth ? desktopSearch : document.getElementById('searchTerm');
            if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
                event.preventDefault();
                if (!search) {
                    navigate('/search');
                    return;
                }
                search.focus();
                search.select();
            } else if (event.key === 'Escape' && document.activeElement === search) {
                search.blur();
            }
        }, {signal});
    }

    function initCountPolling(signal, cleanup) {
        if (!document.querySelector('[data-unread-badge]')) return;
        let polling = false;
        const feed = document.querySelector('.activity-feed');
        const actor = document.getElementById('sidebar')?.dataset.actor;
        let refreshDesk = false;
        const notice = document.querySelector('[data-list-changed]');
        const approvals = document.body.matches('.inbox-page');
        const listCount = notice && document.querySelector(approvals ? '[data-pending-count]' : '[data-unread-count]');
        function update(kind, value) {
            document.querySelectorAll('[data-' + kind + '-badge]').forEach(badge => {
                badge.textContent = value > 99 ? '99+' : String(value);
                badge.classList.toggle('is-hidden', value === 0);
            });
            document.querySelectorAll('[data-' + kind + '-count]').forEach(node => {
                node.textContent = String(value);
                if (node.matches('.tab-count')) node.classList.toggle('is-hidden', value === 0);
            });
        }

        async function poll() {
            if (polling || document.hidden) return;
            polling = true;
            try {
                const queue = feed?.querySelector('.awaiting');
                const kind = queue?.dataset.kind || 'all';
                const full = refreshDesk;
                let result, counts;
                if (queue) {
                    const path = full ? '/dashboard' : '/dashboard/queue';
                    const query = new URLSearchParams({queueKind: kind});
                    if (!full) query.set('version', queue.dataset.version);
                    result = await fetch(path + '?' + query, {
                        signal, cache: 'no-store', headers: {'X-Flow-Refresh': '1'}
                    });
                    if (!result.ok || result.redirected || !result.headers.has('X-Flow-Actor')) return;
                    const header = name => result.headers.get('X-Flow-' + name);
                    counts = {actor: header('Actor'), today: header('Day'), chat: Number(header('Chat')),
                        pending: Number(header('Pending')), unread: Number(header('Unread'))};
                } else {
                    const params = document.querySelector('#chat') ? '?includeChat=false' : '';
                    result = await fetch('/api/notifications/unread-count' + params, {
                        signal, headers: { Accept: 'application/json' }, cache: 'no-store'
                    });
                    if (!result.ok || result.redirected) return;
                    counts = await result.json();
                }
                const { unread, pending, chat, today, actor: current } = counts;
                if (signal.aborted) return;
                if (actor && current != null && String(current) !== actor) {
                    // 其他标签页切换了账号。编辑中的表单不自动刷新，也不混入新账号的消息。
                    if (feed) location.reload();
                    return;
                }
                if (!Number.isInteger(unread) || !Number.isInteger(pending)) return;
                if (listCount && Number(listCount.textContent) !== (approvals ? pending : unread)) {
                    // 不覆盖正在填写的审批意见。
                    notice.classList.remove('is-hidden');
                }
                if (Number.isInteger(chat) && !document.querySelector('#chat')) update('chat', chat);
                if (queue && !full && document.querySelector('.week-strip [data-date]')?.dataset.date !== today) {
                    refreshDesk = true;
                    queueMicrotask(poll);
                    return;
                }
                update('unread', unread);
                update('pending', pending);
                const readAll = document.querySelector('[data-read-all]');
                if (readAll) readAll.disabled = unread === 0;
                if (queue?.isConnected && !queue.hasAttribute('aria-busy') && result.status === 200) {
                    const doc = new DOMParser().parseFromString(await result.text(), 'text/html');
                    const next = doc.querySelector('.awaiting');
                    if (signal.aborted || !next || !queue.isConnected || queue.hasAttribute('aria-busy')) return;
                    if (next.dataset.actor !== queue.dataset.actor) return location.reload();
                    const active = document.activeElement;
                    const queuedLink = queue.contains(active) ? active.getAttribute('href') : null;
                    const agenda = document.querySelector('.agenda');
                    const selected = agenda?.dataset.selected;
                    if (selected && full) doc.querySelector('.agenda').dataset.selected = selected;
                    queue.replaceWith(next);
                    for (const selector of ['.welcome-copy', '.recent-wrap', '.agenda', '.figures', '.distribution']) {
                        const updated = doc.querySelector(selector);
                        const old = document.querySelector(selector);
                        if (updated && old && !old.isEqualNode(updated)) old.replaceWith(updated);
                    }
                    refreshDesk = false;
                    document.dispatchEvent(new Event('queueupdated'));
                    if (queuedLink) {
                        const anchor = [...next.querySelectorAll('a')].find(a => a.getAttribute('href') === queuedLink);
                        (anchor || next.querySelector('.panel-link'))?.focus({preventScroll: true});
                    }
                }
            } catch {
                // 保留当前页面，下一轮重试。
            } finally {
                polling = false;
            }
        }
        document.addEventListener('approvalchatupdated', poll, {signal});
        const timer = window.setInterval(poll, 30000);
        cleanup(() => clearInterval(timer));
        // 其他标签页更改日程或提交申请不一定产生未读消息。
        function resume() {
            if (document.hidden) return;
            if (feed) refreshDesk = true;
            poll();
        }
        document.addEventListener('visibilitychange', resume, {signal});
        window.addEventListener('pageshow', event => { if (event.persisted) resume(); }, {signal});
    }
})();
