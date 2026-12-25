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
        initFlashMessages();
        initConfirmForms();
        initPasswordToggles();
        initApplicationForm();
        initDecisionForms();
        initQueueLinks();
        initUnreadPolling();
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
            if (event.key === 'Escape') {
                close();
            }
        });
    }

    function initFlashMessages() {
        document.querySelectorAll('[data-flash]').forEach(function (flash) {
            var closeButton = flash.querySelector('[data-dismiss]');
            function dismiss() {
                flash.classList.add('is-leaving');
                window.setTimeout(function () {
                    if (flash.parentNode) {
                        flash.parentNode.removeChild(flash);
                    }
                }, 260);
            }
            if (closeButton) {
                closeButton.addEventListener('click', dismiss);
            }
            window.setTimeout(dismiss, 6500);
        });
    }

    function initConfirmForms() {
        document.addEventListener('submit', function (event) {
            var form = event.target;
            if (form && form.matches && form.matches('form[data-confirm]')) {
                var message = form.getAttribute('data-confirm') || '确认执行该操作吗？';
                if (!window.confirm(message)) {
                    event.preventDefault();
                }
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

    function initApplicationForm() {
        const form = document.querySelector('.request-page form[data-application]');
        if (!form) return;

        const { startDate, endDate, reason, priority } = form.elements;
        const duration = document.getElementById('duration');
        const counter = document.getElementById('reasonCount');
        const priorityTip = document.getElementById('priorityTip');

        function updateHints() {
            counter.textContent = reason.value.length + ' / ' + reason.maxLength;
            priorityTip.hidden = priority.value !== 'URGENT';
            if (!startDate || !endDate) return;

            endDate.min = startDate.value;
            const days = (endDate.valueAsNumber - startDate.valueAsNumber) / 86400000 + 1;
            duration.textContent = !Number.isFinite(days)
                ? '按自然日计算，包含起止当天。'
                : days > 0 ? '共 ' + days + ' 天（含起止当天）' : '结束日期不能早于开始日期';
        }

        form.addEventListener('input', updateHints);
        window.addEventListener('pageshow', updateHints);
        updateHints();
    }

    function initQueueLinks() {
        const desktop = window.matchMedia('(min-width: 1024px)');
        document.querySelectorAll('[data-queue]').forEach(link => {
            const detail = link.href;
            const update = () => { link.href = desktop.matches ? link.dataset.queue : detail; };
            desktop.addEventListener('change', update);
            update();
        });
    }

    function initDecisionForms() {
        // 详情页和待办阅读区使用同一份表单。
        document.addEventListener('click', event => {
            const button = event.target.closest('form[data-decision-form] button[name="decision"]');
            if (!button) return;
            const comment = button.form.elements.comment;
            comment.required = button.value === 'reject';
            comment.placeholder = comment.required ? '驳回申请必须填写审批意见' : '填写审批意见（选填）';
            comment.setCustomValidity(comment.required && !comment.value.trim() ? '请填写驳回原因' : '');
        });
        document.addEventListener('input', event => {
            if (event.target.matches('form[data-decision-form] textarea')) event.target.setCustomValidity('');
        });
    }

    function initSearch() {
        var search = document.getElementById('requestSearch');
        if (!search) return;
        if (/Mac|iPhone|iPad/.test(navigator.platform)) {
            document.getElementById('searchKey').textContent = '⌘ K';
        }
        document.addEventListener('keydown', function (event) {
            if (!search.offsetWidth || document.body.classList.contains('sidebar-open')) return;
            if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
                event.preventDefault();
                search.focus();
                search.select();
            } else if (event.key === 'Escape' && document.activeElement === search) {
                search.blur();
            }
        });
    }

    function initUnreadPolling() {
        if (!document.querySelector('[data-unread-badge]') && !document.querySelector('.sidebar')) {
            return;
        }
        function applyUnread(count) {
            document.querySelectorAll('[data-unread-badge]').forEach(function (badge) {
                badge.textContent = count > 99 ? '99+' : String(count);
                badge.classList.toggle('is-hidden', count === 0);
            });
            document.querySelectorAll('[data-unread-count]').forEach(function (node) {
                node.textContent = String(count);
            });
        }
        window.setInterval(function () {
            fetch('/api/notifications/unread-count', {
                headers: { 'Accept': 'application/json' },
                credentials: 'same-origin'
            }).then(function (response) {
                if (!response.ok || !response.headers.get('content-type') || response.headers.get('content-type').indexOf('application/json') === -1) {
                    return null;
                }
                return response.json();
            }).then(function (data) {
                if (data && typeof data.unread === 'number') {
                    applyUnread(data.unread);
                }
            }).catch(function () {
                // 网络短暂波动时保持现有角标，下一页请求会自动刷新。
            });
        }, 30000);
    }
})();
