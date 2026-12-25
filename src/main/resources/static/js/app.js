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
        initDemoAccounts();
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

    function initDemoAccounts() {
        var buttons = document.querySelectorAll('[data-demo-username]');
        if (!buttons.length) {
            return;
        }
        function selectAccount(selected) {
            buttons.forEach(function (item) {
                item.setAttribute('aria-pressed', String(item === selected));
            });
        }
        document.getElementById('loginForm').addEventListener('input', function () {
            selectAccount(null);
        });
        buttons.forEach(function (button) {
            button.addEventListener('click', function () {
                selectAccount(button);
                var username = document.getElementById('username');
                var password = document.getElementById('password');
                if (!username || !password) {
                    return;
                }
                username.value = button.getAttribute('data-demo-username') || '';
                password.value = button.getAttribute('data-demo-password') || '';
                username.classList.remove('is-invalid');
                password.classList.remove('is-invalid');
                password.focus();
            });
        });
    }

    function initApplicationForm() {
        var radios = document.querySelectorAll('.request-page input[name="type"]');
        if (!radios.length) {
            return;
        }
        var panels = document.querySelectorAll('[data-types]');
        const examples = {
            LEAVE: '申请两天年假', EXPENSE: '上海客户现场差旅报销', TRIP: '杭州客户现场调研',
            PROCUREMENT: '会议室设备采购', SEAL: '服务合同用印'
        };
        const start = document.getElementById('startDate');
        const end = document.getElementById('endDate');
        const reason = document.getElementById('reason');
        const priority = document.getElementById('priority');

        function hints() {
            const days = (end.valueAsNumber - start.valueAsNumber) / 86400000 + 1;
            end.min = start.value;
            document.getElementById('duration').textContent = !Number.isFinite(days)
                ? '按自然日计算，包含起止当天。'
                : days > 0 ? '共 ' + days + ' 天（含起止当天）' : '结束日期不能早于开始日期';
            document.getElementById('reasonCount').textContent = reason.value.length + ' / 2000';
            document.getElementById('priorityTip').hidden = priority.value !== 'URGENT';
        }
        [start, end, reason, priority].forEach(field => field.addEventListener('input', hints));
        hints();

        function applyRequired(input, isVisible) {
            if (input.hasAttribute('data-required-for')) {
                input.required = isVisible;
            }
        }

        function update() {
            var checked = document.querySelector('input[name="type"]:checked');
            if (!checked) {
                return;
            }
            var selected = checked.value;
            document.getElementById('title').placeholder = examples[selected] ? '例如 ' + examples[selected] : '简要概括申请事项';
            var description = document.getElementById('typeDescription');
            if (description) {
                description.textContent = checked.dataset.description || '';
            }
            panels.forEach(function (panel) {
                var types = (panel.getAttribute('data-types') || '').split(/\s+/);
                var visible = types.indexOf(selected) !== -1;
                panel.classList.toggle('is-hidden', !visible);
                panel.querySelectorAll('input, select, textarea').forEach(function (input) {
                    input.disabled = !visible;
                    applyRequired(input, visible);
                });
            });
            var preview = document.getElementById('flowPreview');
            if (preview) {
                var raw = checked.getAttribute('data-steps') || '';
                preview.innerHTML = '';
                if (!raw) {
                    var empty = document.createElement('div');
                    empty.className = 'mini-empty';
                    empty.textContent = '该类型暂未配置审批步骤';
                    preview.appendChild(empty);
                } else {
                    raw.split('|').forEach(function (item, index) {
                        var parts = item.split('~');
                        if (index > 0) {
                            var connector = document.createElement('div');
                            connector.className = 'flow-preview-connector';
                            preview.appendChild(connector);
                        }
                        var step = document.createElement('div');
                        step.className = 'flow-preview-step';
                        var number = document.createElement('span');
                        number.className = 'flow-preview-num';
                        number.textContent = String(index + 1);
                        var label = document.createElement('span');
                        label.textContent = (parts[0] || '') + (parts[1] ? ' · ' + parts[1] : '');
                        step.appendChild(number);
                        step.appendChild(label);
                        preview.appendChild(step);
                    });
                }
            }
        }

        radios.forEach(function (radio) {
            radio.addEventListener('change', update);
        });
        update();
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
