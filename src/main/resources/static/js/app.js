(function () {
    'use strict';

    function ready(fn) {
        if (document.readyState === 'loading') {
            document.addEventListener('DOMContentLoaded', fn);
        } else {
            fn();
        }
    }

    ready(function () {
        initSidebar();
        initPasswordToggles();
        initApplicationForm();
        initDecisionForms();
        initQueueLinks();
        initCountPolling();
        initSearch();
    });

    function initSidebar() {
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
        compact.addEventListener('change', reset);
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
        });
        overlay.addEventListener('click', close);
        document.getElementById('sidebarClose').addEventListener('click', close);
        document.addEventListener('keydown', function (event) {
            if (event.key === 'Escape' && document.body.classList.contains('sidebar-open')) {
                close();
            }
        });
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

    document.getElementById('printRequest')?.addEventListener('click', () => window.print());

    function initApplicationForm() {
        const form = document.querySelector('.request-page form[data-application]');
        if (!form) return;

        const submit = form.querySelector('button[type="submit"]');
        if (!submit.disabled) {
            form.addEventListener('submit', event => {
                if (event.defaultPrevented || event.submitter?.formNoValidate) return;
                if (submit.disabled) event.preventDefault();
                else submit.disabled = true;
            });
            window.addEventListener('pageshow', event => {
                if (event.persisted) submit.disabled = false;
            });
        }

        const { reason, priority } = form.elements;
        const counter = document.getElementById('reasonCount');
        const priorityTip = document.getElementById('priorityTip');

        function updateHints() {
            counter.textContent = reason.value.length + ' / ' + reason.maxLength;
            priorityTip.hidden = priority.value !== 'URGENT';
        }

        form.addEventListener('input', updateHints);
        window.addEventListener('pageshow', updateHints);
        updateHints();
    }

    function initQueueLinks() {
        const desktop = window.matchMedia('(min-width: 1024px)');
        function update() {
            document.querySelectorAll('[data-queue]').forEach(link => {
                link.dataset.detail ||= link.href;
                link.href = desktop.matches ? link.dataset.queue : link.dataset.detail;
            });
        }
        desktop.addEventListener('change', update);
        document.addEventListener('queueupdated', update);
        update();
    }

    function initDecisionForms() {
        // 详情页和待办阅读区使用同一份表单。
        document.addEventListener('click', event => {
            const button = event.target.closest('form[data-decision-form] button[name="decision"]');
            if (!button) return;
            const comment = button.form.elements.comment;
            comment.required = button.value !== 'approve';
            comment.placeholder = comment.required ? '请填写需要补正的内容或驳回原因' : '填写审批意见（选填）';
            comment.dispatchEvent(new Event('change', { bubbles: true }));
        });
    }

    function initSearch() {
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
                    location.assign('/search');
                    return;
                }
                search.focus();
                search.select();
            } else if (event.key === 'Escape' && document.activeElement === search) {
                search.blur();
            }
        });
    }

    function initCountPolling() {
        if (!document.querySelector('[data-unread-badge]')) return;
        let polling = false;
        const feed = document.querySelector('.activity-feed');
        const notice = document.querySelector('[data-list-changed]');
        const count = kind => Number(document.querySelector('[data-' + kind + '-count]')?.textContent);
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
                const result = await fetch('/api/notifications/unread-count' + (feed ? '?dashboard=true' : ''), {
                    headers: { Accept: 'application/json' }, cache: 'no-store'
                });
                if (!result.ok || result.redirected) return;
                const { unread, pending, queueVersion, chat } = await result.json();
                if (!Number.isInteger(unread) || !Number.isInteger(pending)) return;
                if (notice && (document.body.matches('.inbox-page')
                        ? count('pending') !== pending : count('unread') !== unread)) {
                    // 不覆盖正在填写的审批意见。
                    notice.classList.remove('is-hidden');
                }
                if (Number.isInteger(chat) && !document.querySelector('#chat')) update('chat', chat);
                const unreadChanged = document.querySelector('[data-unread-badge]')?.textContent.trim() !== (unread > 99 ? '99+' : String(unread));
                update('unread', unread);
                update('pending', pending);
                const readAll = document.querySelector('[data-read-all]');
                if (readAll) readAll.disabled = unread === 0;
                const queue = feed?.querySelector('.awaiting');
                if (queue && Number.isInteger(queueVersion) && (unreadChanged || Number(queue.dataset.version) !== queueVersion)) {
                    const page = await fetch('/dashboard', { cache: 'no-store' });
                    if (!page.ok || page.redirected) return;
                    const doc = new DOMParser().parseFromString(await page.text(), 'text/html');
                    const next = doc.querySelector('.awaiting');
                    if (!next) return;
                    queue.replaceWith(next);
                    for (const selector of ['.recent-wrap', '.agenda', '.figures', '.distribution', '.desk-bulletins']) {
                        const updated = doc.querySelector(selector);
                        if (updated) document.querySelector(selector)?.replaceWith(updated);
                    }
                    document.dispatchEvent(new Event('queueupdated'));
                }
            } catch {
                // 保留当前页面，下一轮重试。
            } finally {
                polling = false;
            }
        }
        window.setInterval(poll, 30000);
        document.addEventListener('visibilitychange', poll);
        window.addEventListener('pageshow', event => { if (event.persisted) poll(); });
    }
})();
