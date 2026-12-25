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
        initUnreadPolling();
    });

    function initSidebar() {
        var toggle = document.getElementById('menuToggle');
        var overlay = document.getElementById('sidebarOverlay');
        if (!toggle) {
            return;
        }
        function close() {
            document.body.classList.remove('sidebar-open');
        }
        toggle.addEventListener('click', function () {
            document.body.classList.toggle('sidebar-open');
        });
        if (overlay) {
            overlay.addEventListener('click', close);
        }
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
        buttons.forEach(function (button) {
            button.addEventListener('click', function () {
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
        var radios = document.querySelectorAll('input[name="type"]');
        if (!radios.length) {
            return;
        }
        var panels = document.querySelectorAll('[data-types]');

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
            panels.forEach(function (panel) {
                var types = (panel.getAttribute('data-types') || '').split(/\s+/);
                var visible = types.indexOf(selected) !== -1;
                panel.classList.toggle('is-hidden', !visible);
                panel.querySelectorAll('input, select, textarea').forEach(function (input) {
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

    function initDecisionForms() {
        document.querySelectorAll('form[data-decision-form]').forEach(function (form) {
            var textarea = form.querySelector('textarea');
            if (!textarea) {
                return;
            }
            form.querySelectorAll('button[name="decision"]').forEach(function (button) {
                button.addEventListener('click', function () {
                    if (button.value === 'reject') {
                        textarea.required = true;
                        textarea.placeholder = '驳回申请必须填写审批意见';
                    } else {
                        textarea.required = false;
                        textarea.placeholder = '填写审批意见（选填）';
                    }
                });
            });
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
