'use strict';
FlowPage.register('request', ({cleanup, signal, beforeLeave, navigate}) => {
    const form = document.querySelector('[data-application]');
    const lines = document.getElementById('lines');
    if (lines) {
        const template = document.getElementById('lineTemplate');
        const add = document.getElementById('addLine');
        const hint = document.getElementById('amountHint');
        const initialHint = hint.textContent;
        const amount = form.elements.amount;
        let manualValue = lines.childElementCount ? '' : amount.value;

        function calculate() {
            let cents = 0n;
            let complete = true;
            Array.from(lines.children).forEach((row, index) => {
                const fields = {};
                for (const input of row.querySelectorAll('[data-key]')) {
                    const key = input.dataset.key;
                    input.name = 'details.lines[' + index + '].' + key;
                    fields[key] = input.value;
                }
                const price = row.querySelector('[data-key="price"]');
                const qty = fields.quantity ?? '1';
                const validPrice = /^\d{1,10}(\.\d{1,2})?$/.test(fields.price);
                const zero = validPrice && Number(fields.price) === 0;
                let message = zero ? '明细金额必须大于 0' : '';
                if (!/^[1-9]\d{0,4}$/.test(qty) || !validPrice || zero) {
                    complete = false;
                } else {
                    const [yuan, fraction = ''] = fields.price.split('.');
                    const previous = cents;
                    cents += BigInt(yuan + fraction.padEnd(2, '0')) * BigInt(qty);
                    // 合计只读，必须在使总额首次越界的可编辑行上拦截提交。
                    if (previous <= 999999999999n && cents > 999999999999n) {
                        message = '合计金额不能超过 9,999,999,999.99 元';
                    }
                }
                if (price.validity.customError || message) {
                    price.setCustomValidity(message);
                    price.dispatchEvent(new Event('validitychange', {bubbles: true}));
                }
            });
            const count = lines.childElementCount;
            add.disabled = count >= 30;
            amount.readOnly = count > 0;
            amount.value = count ? (complete ? (cents / 100n) + '.' + String(cents % 100n).padStart(2, '0') : '') : manualValue;
            hint.textContent = count ? (complete ? '已合计 ' + count + ' 项明细' : '请补全明细后核对金额') : initialHint;
            if (cents > 999999999999n) hint.textContent = '金额超出上限，请核对明细';
            amount.dispatchEvent(new Event('change', {bubbles: true}));
        }
        add.addEventListener('click', () => {
            if (lines.childElementCount >= 30) return;
            if (!lines.childElementCount) manualValue = amount.value;
            lines.append(template.content.cloneNode(true));
            calculate();
            lines.lastElementChild.querySelector('input').focus();
        });
        lines.addEventListener('click', event => {
            const button = event.target.closest('.remove-line');
            if (!button) return;
            button.closest('.entry-row').remove();
            calculate();
        });
        lines.addEventListener('input', calculate);
        if (lines.childElementCount) calculate();
    }

    const period = form.querySelector('.request-period');
    if (period) {
        const warning = document.createElement('p');
        warning.className = 'conflict-hint span-3';
        warning.hidden = true;
        warning.setAttribute('role', 'status');
        warning.textContent = '这段时间已有其他安排，请核对日期。';
        period.append(warning);
        let timer;
        let request;
        cleanup(() => { clearTimeout(timer); request?.abort(); });
        function check() {
            clearTimeout(timer);
            request?.abort();
            warning.hidden = true;
            const start = form.elements.startDate.value;
            const end = form.elements.endDate.value;
            if (start.length !== 10 || end.length !== 10 || end < start) return;
            timer = setTimeout(async () => {
                request = new AbortController();
                try {
                    const query = new URLSearchParams({ start, end });
                    const result = await fetch('/api/calendar/check?' + query, { signal: request.signal });
                    if (result.ok && !result.redirected) warning.hidden = !(await result.json());
                } catch { /* 提示为辅助校验，网络故障不阻断录入。 */ }
            }, 240);
        }
        period.addEventListener('input', check);
        period.addEventListener('change', check);
        check();
    }

    const preview = document.getElementById('flowPreview');
    if (preview?.dataset.threshold) {
        const {unit, threshold} = preview.dataset;
        function condition() {
            if (unit === '天') {
                const from = form.elements.startDate.value;
                const to = form.elements.endDate.value;
                if (from.length !== 10 || to.length !== 10 ||
                    !form.elements.startDate.validity.valid || !form.elements.endDate.validity.valid) return 0;
                return (Date.parse(to) - Date.parse(from)) / 86400000 + 1;
            }
            const raw = unit === '份' ? form.elements['details.copies'].value : FlowUI.moneyValue(form.elements.amount);
            const pattern = unit === '份' ? /^[1-9]\d{0,4}$/ : /^\d{1,10}(\.\d{1,2})?$/;
            return pattern.test(raw) ? Number(raw) : 0;
        }
        function updatePath() {
            const v = condition();
            const valid = v > 0;
            const high = v >= Number(threshold);
            let count = 0;
            for (const row of preview.children) {
                row.hidden = valid && row.dataset.route === (high ? 'LOW' : 'HIGH');
                if (!row.hidden) count++;
            }
            document.getElementById('routeMatch').textContent = valid
                ? (high ? '加审 · ' : '常规 · ') + v + (high ? ' ≥ ' : ' < ') + threshold + ' ' + unit
                : '满 ' + threshold + ' ' + unit + ' 需加审';
            document.getElementById('routeCount').textContent = valid ? '共 ' + count + ' 级' : '待匹配';
        }
        form.addEventListener('input', updatePath);
        form.addEventListener('change', updatePath);
        form.addEventListener('validitychange', updatePath);
        updatePath();
    }

    const uploads = document.getElementById('uploads');
    const chosen = document.getElementById('chosenFiles');
    const error = document.getElementById('uploadError');
    let selected = [];
    function sync() {
        const transfer = new DataTransfer();
        chosen.replaceChildren();
        selected.forEach((file, index) => {
            transfer.items.add(file);
            const row = document.createElement('div');
            const name = document.createElement('span');
            const button = document.createElement('button');
            row.className = 'file-row';
            name.textContent = file.name + ' · ' + Math.ceil(file.size / 1024) + ' KB';
            button.textContent = '移除';
            button.type = 'button';
            button.addEventListener('click', () => { selected.splice(index, 1); sync(); });
            row.append(name, button);
            chosen.append(row);
        });
        uploads.files = transfer.files;
        const existing = form.querySelectorAll('input[name=removed]:not(:checked)').length;
        let message = '';
        if (existing + selected.length > 5) message = '最多上传 5 个附件，请移除多余文件';
        else if (selected.some(f => !f.size)) message = '请移除空文件';
        else if (selected.some(f => f.size > 5242880)) message = '单个附件不能超过 5 MB';
        else if (selected.some(f => !/\.(png|jpe?g|pdf)$/i.test(f.name))) message = '仅支持 PDF、PNG 和 JPG 格式';
        error.textContent = message;
        error.hidden = !message;
    }
    uploads.addEventListener('change', () => {
        if (uploads.files.length) document.getElementById('reselectFiles')?.remove();
        selected.push(...uploads.files);
        sync();
    });
    form.querySelectorAll('input[name=removed]').forEach(item => item.addEventListener('change', sync));
    form.addEventListener('submit', e => {
        // 草稿允许缺项。已填的日期和金额若不能无损回填，先保留当前输入供修改。
        if (e.submitter?.id === 'saveDraft') {
            for (const field of form.querySelectorAll('#amount, #startDate, #endDate, [data-key=price]')) {
                if (field.value && !field.reportValidity()) {
                    e.preventDefault();
                    return;
                }
            }
        }
        if (!error.hidden) {
            e.preventDefault();
            uploads.focus();
        }
    });

    // 只在离开时比较表单，不把申请内容或附件写进浏览器存储。
    const snapshot = () => JSON.stringify([...new FormData(form)].map(([name, value]) =>
        [name, value instanceof File ? [value.name, value.size] : value]));
    const initial = snapshot();
    const dirty = () => form.dataset.unsaved === 'true' || initial !== snapshot();
    const dialog = document.getElementById('discardApplication');
    const index = history.state?.flowIndex;
    let confirmedBack;
    beforeLeave(({url, form: submitting, context}) => {
        if (submitting === form || context?.discardApplication || confirmedBack === url.href || !dirty()) return true;
        if (!dialog.open) {
            // 手机侧栏打开时主内容区不可交互，先收起侧栏再打开确认框。
            if (document.body.classList.contains('sidebar-open')) document.getElementById('sidebarClose').click();
            const delta = history.state?.flowIndex - index;
            dialog.returnValue = '';
            dialog.onclose = () => {
                if (dialog.returnValue !== 'discard' || signal.aborted) return;
                if (delta) {
                    // 原后退操作被导航器回退后，重走该条历史记录，不额外压入一个页面。
                    confirmedBack = url.href;
                    history.go(delta);
                } else navigate(url, {context: {discardApplication: true}});
            };
            dialog.showModal();
        }
        return false;
    });
    form.addEventListener('input', () => { confirmedBack = null; });
    window.addEventListener('beforeunload', event => {
        if (!dirty()) return;
        event.preventDefault();
        event.returnValue = true;
    }, {signal});
});
