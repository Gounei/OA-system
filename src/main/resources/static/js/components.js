// 同一套控件也用于动态添加的审批节点和待办阅读区。
const FlowUI = (() => {
    'use strict';

    async function people(url, signal) {
        const response = await fetch(url, {signal, cache: 'no-store', headers: {Accept: 'application/json'}});
        if (!response.ok || response.redirected) throw new Error('通讯录暂不可用');
        const page = await response.json();
        if (String(page.actor) !== document.getElementById('sidebar')?.dataset.actor) throw new Error('账号已切换');
        return page;
    }

    function directoryOptions(select, plugins) {
        const single = !select.multiple;
        const controller = new AbortController();
        let failed = false;
        let matchedQuery = '';
        const matches = new Set();
        const urlFor = (q, page) => '/api/people?' + new URLSearchParams({
            q, page, ...(single && {self: true}), ...(select.dataset.exclude && {exclude: select.dataset.exclude})
        });
        return {
            plugins: single ? [...plugins, 'virtual_scroll'] : {remove_button: {title: '移除'}, virtual_scroll: {}},
            preload: single ? false : 'focus', maxOptions: null, searchField: [],
            shouldLoad: query => !single || query.length > 0,
            onInitialize() {
                this.on('destroy', () => controller.abort());
                if (single) {
                    // 首屏已由模板渲染，立即让虚拟滚动记录默认项，避免首个按键取消初始加载。
                    this.setNextUrl('', urlFor('', 1));
                    this.loadCallback([]);
                }
            },
            // 单选保留首屏和已选人员。输入关键词后，只显示服务端命中的 ID。
            ...(single && {score: q => item => matchedQuery === q && matches.has(item.value) ? 1 : 0}),
            firstUrl: q => urlFor(q, 0),
            async load(query, done) {
                if (controller.signal.aborted) return;
                const url = new URL(this.getUrl(query), location.href);
                const index = Number(url.searchParams.get('page'));
                try {
                    const page = await people(url, controller.signal);
                    if (!select.isConnected) return;
                    if (query === this.lastValue) failed = false;
                    if (page.more) this.setNextUrl(query, urlFor(query, index + 1));
                    if (single && query === this.lastValue) {
                        if (index === 0) matches.clear();
                        matchedQuery = query;
                        page.items.forEach(p => matches.add(String(p.id)));
                    }
                    done(page.items.map(p => ({
                        value: String(p.id), text: [p.name, p.unit, p.code].filter(Boolean).join(' · ')
                            + (select.name === 'assigneeId' && p.id === page.actor ? '（我）' : '')
                    })));
                } catch {
                    if (!select.isConnected) return;
                    // 失败时停止自动翻页，用户修改搜索词或重新展开后再请求。
                    if (query === this.lastValue) {
                        failed = true;
                        this.clearPagination();
                    }
                    done([]);
                }
            },
            render: {
                loading_more: () => single ? null : '<div>继续滚动加载更多</div>',
                no_more_results: () => null,
                no_results: () => failed ? '<div class="no-results">查询失败，请重试</div>' : '<div class="no-results">没有匹配的员工</div>'
            }
        };
    }

    // 原生模态窗口在浏览器顶层，菜单须在同一窗口中，并跟随窗口内的滚动。
    function positionMenu(choice, search, dialog) {
        // 搜索、滚动与窄屏下都按控件位置计算空间。长列表在菜单内部滚动。
        choice.hook('after', 'positionDropdown', () => {
            if (!choice.isOpen) return;
            const menu = choice.dropdown;
            const anchor = choice.control.getBoundingClientRect();
            const width = Math.min(innerWidth - 24, Math.max(anchor.width, search ? 208 : 150));
            const below = innerHeight - anchor.bottom;
            const above = below < (search ? 340 : 300) && anchor.top > below;
            menu.style.width = width + 'px';
            menu.style.left = (dialog ? 0 : scrollX) + Math.max(12, Math.min(innerWidth - width - 12, anchor.left)) + 'px';
            menu.style.top = (dialog ? 0 : scrollY) + (above ? anchor.top - 10 : anchor.bottom) + 'px';
            menu.classList.toggle('above', above);
            const space = (above ? anchor.top : below) - (search ? 60 : 14);
            choice.dropdown_content.style.maxHeight = Math.max(68, Math.min(space, 282)) + 'px';
        });
        if (dialog) {
            const body = dialog.querySelector('.work-dialog-body');
            const reposition = () => { if (choice.isOpen) choice.positionDropdown(); };
            body?.addEventListener('scroll', reposition, {passive: true});
            choice.on('destroy', () => body?.removeEventListener('scroll', reposition));
        }
    }

    function enhanceSelect(select) {
        if (!window.TomSelect || select.tomselect || select.hasAttribute('data-native')) return;
        const label = select.labels[0]?.textContent.replace('*', '').trim() || select.getAttribute('aria-label');
        const dialog = select.closest('dialog.work-dialog');
        if (select.multiple) {
            const control = new TomSelect(select, {
                plugins: { remove_button: { title: '移除' } },
                maxItems: Number(select.dataset.limit || 20), maxOptions: 80, closeAfterSelect: false, hideSelected: true,
                placeholder: '搜索姓名、部门或工号',
                render: { no_results: () => '<div class="no-results">没有匹配的员工</div>' },
                ...(dialog && {dropdownParent: '#' + dialog.id}),
                ...(select.hasAttribute('data-directory') && directoryOptions(select))
            });
            if (dialog) positionMenu(control, false, dialog);
            control.control_input.setAttribute('aria-label', label);
            return;
        }
        const search = select.options.length > 5 || ['managerId', 'departmentId', 'action'].includes(select.name) || select.id === 'recipient';
        const plugins = ['no_backspace_delete'];
        if (search) plugins.push('dropdown_input');
        select.setAttribute('aria-label', label);
        // 只保留模板明确提供的「全部」「暂不指定」等选项。切换单选时组件会临时生成空 option。
        const empty = select.querySelector('option[value=""]');
        const choice = new TomSelect(select, {
            plugins,
            allowEmptyOption: !select.required && !!empty?.textContent.trim(),
            ...(!search && { controlInput: null }),
            openOnFocus: false,
            closeAfterSelect: true,
            maxOptions: null,
            refreshThrottle: 0,
            dropdownParent: dialog ? '#' + dialog.id : 'body',
            render: { no_results: () => '<div class="no-results">没有匹配的选项</div>' },
            ...(select.hasAttribute('data-directory') && directoryOptions(select, plugins))
        });
        // 组件会移动原生 option。仅同步外部修改的值，避免 change_listener 按新 DOM 顺序重建选项。
        function syncValue() {
            if (choice.getValue() !== select.value) choice.setValue(select.value, true);
        }
        select.addEventListener('change', syncValue);
        choice.on('destroy', () => select.removeEventListener('change', syncValue));
        // 已选会议室可能随参会人数变化而失效。键盘只在可用选项间移动。
        const activate = choice.setActiveOption.bind(choice);
        choice.hook('instead', 'setActiveOption', (option, scroll) =>
            activate(option?.matches('[aria-disabled=true]') ? choice.selectable()[0] : option, scroll));
        positionMenu(choice, search, dialog);
        // Tab 只移动焦点。使用点击、空格或方向键时才展开，搜索框不会截走 Tab。
        choice.hook('before', 'open', () => {
            if (choice.isOpen) return;
            // Escape 关闭或由表单改值后，方向键从当前选中项继续。
            choice.clearActiveOption();
            choice.refreshOptions(false);
        });
        choice.hook('instead', 'onClick', () => choice.isOpen ? choice.close() : choice.open());
        choice.focus_node.addEventListener('keydown', event => {
            if (!choice.isOpen && (event.key === ' ' || event.key === 'Enter')) {
                event.preventDefault();
                event.stopImmediatePropagation();
                choice.open();
            }
        }, true);
        choice.focus_node.setAttribute('aria-label', label);
        if (!search && choice.settings.placeholder) choice.control.dataset.placeholder = choice.settings.placeholder;
        if (search) {
            choice.control_input.placeholder = '搜索' + label;
            choice.control_input.setAttribute('aria-label', '搜索' + label);
        }
        if (select.required) choice.focus_node.setAttribute('aria-required', 'true');
    }

    function confirmations() {
        const dialog = document.getElementById('confirmDialog');
        const button = dialog.querySelector('[value="confirm"]');
        let pending;
        let accepted;
        document.addEventListener('submit', event => {
            const form = event.target;
            if (!form.matches('[data-confirm]') || form === accepted) return;
            event.preventDefault();
            if (pending) return;
            pending = { form, submitter: event.submitter };
            const name = form.dataset.action;
            dialog.querySelector('h2').textContent = name;
            dialog.querySelector('p').textContent = form.dataset.confirm;
            button.textContent = '确认' + name;
            button.className = form.dataset.safe === 'true' ? 'btn btn-primary' : 'btn btn-danger-solid';
            dialog.returnValue = '';
            dialog.showModal();
        });
        dialog.addEventListener('click', event => {
            if (event.target !== dialog) return;
            const rect = dialog.getBoundingClientRect();
            if (event.clientX < rect.left || event.clientX > rect.right ||
                event.clientY < rect.top || event.clientY > rect.bottom) dialog.close('cancel');
        });
        dialog.addEventListener('close', () => {
            if (!pending) return;
            const { form, submitter } = pending;
            pending = null;
            if (!form.isConnected || dialog.returnValue !== 'confirm') return;
            // 仍通过原表单提交，保留 CSRF、分页及按钮值。
            accepted = form;
            try { form.requestSubmit(submitter || undefined); }
            finally { accepted = null; }
        });
    }

    function mountToast(flash) {
        let stack = document.querySelector('.toast-stack');
        if (!stack) {
            stack = document.createElement('div');
            stack.className = 'toast-stack';
            document.body.append(stack);
        }
        stack.append(flash);
        let timer;
        const close = () => {
            clearTimeout(timer);
            flash.classList.add('is-leaving');
            setTimeout(() => flash.remove(), 220);
        };
        flash.querySelector('[data-dismiss]').addEventListener('click', close);
        if (flash.matches('.flash-error')) return;
        function resume() {
            clearTimeout(timer);
            if (!flash.matches(':hover, :focus-within')) timer = setTimeout(close, 4400);
        }
        flash.addEventListener('pointerenter', () => clearTimeout(timer));
        flash.addEventListener('focusin', () => clearTimeout(timer));
        flash.addEventListener('pointerleave', resume);
        flash.addEventListener('focusout', () => requestAnimationFrame(resume));
        resume();
    }

    function notify(message, error = false) {
        const flash = document.createElement('div');
        flash.className = error ? 'flash flash-error' : 'flash flash-success';
        flash.setAttribute('role', error ? 'alert' : 'status');
        flash.innerHTML = '<svg class="icon" aria-hidden="true"><use href="/icons.svg#check"></use></svg>' +
            '<span></span><button type="button" class="flash-close" data-dismiss aria-label="关闭">' +
            '<svg class="icon-sm"><use href="/icons.svg#x"></use></svg></button>';
        if (error) flash.querySelector('use').setAttribute('href', '/icons.svg#alert-triangle');
        flash.querySelector('span').textContent = message;
        mountToast(flash);
    }

    function tooltips() {
        const tip = document.createElement('div');
        tip.className = 'ui-tip';
        tip.setAttribute('role', 'tooltip');
        tip.hidden = true;
        document.body.append(tip);
        let active;
        let timer;
        function hide() {
            clearTimeout(timer);
            active = null;
            tip.hidden = true;
        }
        function show(event) {
            if (event.pointerType === 'touch') return;
            const node = event.target.closest('[data-tip]');
            if (!node || active === node || node.matches(':disabled')) return;
            hide();
            active = node;
            timer = setTimeout(() => {
                if (!node.isConnected || document.querySelector('dialog[open]')) return;
                const rect = node.getBoundingClientRect();
                tip.textContent = node.dataset.tip;
                tip.hidden = false;
                const center = rect.left + rect.width / 2 - tip.offsetWidth / 2;
                tip.style.left = Math.max(8, Math.min(innerWidth - tip.offsetWidth - 8, center)) + 'px';
                const top = rect.top - tip.offsetHeight - 7;
                tip.style.top = (top < 8 ? rect.bottom + 7 : top) + 'px';
            }, 360);
        }
        document.addEventListener('pointerover', show);
        document.addEventListener('focusin', e => { if (e.target.matches(':focus-visible')) show(e); });
        for (const name of ['focusout', 'pointerout']) {
            document.addEventListener(name, e => {
                if (active && !active.contains(e.relatedTarget)) hide();
            });
        }
        for (const name of ['pointerdown', 'keydown', 'scroll', 'resize']) window.addEventListener(name, hide, true);
    }

    // 路径预览、格式化和提交共用金额解析，非法千分位不能直接拼接。
    function moneyValue(input) {
        return input.value.normalize('NFKC').trim().replace(/^¥\s*/, '')
            .replace(/^\./, '0.').replace(/^(\d{1,3}(?:,\d{3})+)(?=\.|$)/, s => s.replaceAll(',', ''));
    }

    function money(input) {
        const number = () => moneyValue(input);
        const validate = () => {
            const value = number();
            let error = '';
            if (!input.readOnly && input.value) {
                if (!/^\d+(\.\d*)?$/.test(value)) error = '请输入有效的金额';
                else if (value.split('.')[0].length > 10) error = '金额整数部分最多 10 位';
                else if (/\.\d{3}/.test(value)) error = '金额最多保留两位小数';
                else if (Number(value) < 0.01) error = '金额必须大于 0';
            }
            input.setCustomValidity(error);
        };
        const format = () => {
            validate();
            if (input.validity.valid && input.value) {
                input.value = Number(number()).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
            }
        };
        input.type = 'text';
        input.addEventListener('input', validate);
        input.addEventListener('change', validate);
        input.addEventListener('focus', () => { input.value = number(); });
        input.addEventListener('blur', format);
        input.form.addEventListener('formdata', e => e.formData.set(input.name, number()));
        format();
    }

    FlowPage.register('components', ({cleanup}) => {
        const main = document.querySelector('.main-area > main');
        main.querySelectorAll('select').forEach(enhanceSelect);
        main.querySelectorAll('.money-control input').forEach(money);
        main.querySelectorAll('[data-flash]').forEach(mountToast);
        cleanup(() => main.querySelectorAll('select').forEach(select => select.tomselect?.destroy()));
    });
    confirmations();
    tooltips();
    return { enhanceSelect, notify, moneyValue, people };
})();
