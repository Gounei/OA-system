'use strict';
// 仅增强编辑体验。字段解析失败时保留原文本和服务端校验信息。
FlowPage.register('workflow', ({signal}) => {
    const text = document.getElementById('stepsText');
    const template = document.getElementById('stepTemplate');
    const rows = document.getElementById('stepRows');
    const add = document.getElementById('addStep');
    const enabled = text.form.elements.enabled;
    const threshold = document.getElementById('threshold');
    const thresholdHint = document.getElementById('thresholdHint');
    const maxSteps = 6;
    const initial = text.value.split(/\r?\n/).filter(line => line.trim()).map(line => line.split('|'));
    const choices = Array.from(template.content.querySelectorAll('select'),
        select => new Set(Array.from(select.options, option => option.value)));
    enabled.addEventListener('change', () => {
        document.querySelector('[data-enabled-caption]').textContent = enabled.checked ? '启用流程' : '停用流程';
        document.querySelector('[data-stop-impact]').hidden = enabled.checked;
    });
    // 旧表单缺失的选择回填为必选占位，未知编码保留原文供核对。
    if (initial.length > maxSteps || initial.some(parts =>
        ![2, 4].includes(parts.length) || parts[0].length > 60 ||
        parts.slice(1).some((value, index) => !choices[index].has(value)))) return;

    function sync() {
        const entries = Array.from(rows.children);
        const lines = entries.map((row, index) => {
            const input = row.querySelector('input');
            const name = input.value.trim();
            const role = row.querySelector('select').value;
            const mode = row.querySelector('[data-mode]').value;
            const jointHint = row.querySelector('[data-joint-hint]');
            jointHint.hidden = mode !== 'ALL';
            if (!jointHint.hidden) {
                jointHint.textContent = role === 'MANAGER'
                    ? '申请人所在部门的负责人和代理经理均须同意。'
                    : '至少两人会签，所有人同意后通过。';
            }
            input.setCustomValidity(!name ? '请输入节点名称' : name.includes('|') ? '名称中不能包含竖线' : '');
            row.setAttribute('aria-label', '第 ' + (index + 1) + ' 个审批节点');
            row.querySelector('.step-index').textContent = index + 1;
            row.querySelector('[data-move="-1"]').disabled = index === 0;
            row.querySelector('[data-move="1"]').disabled = index === entries.length - 1;
            row.querySelector('[data-remove]').disabled = entries.length === 1;
            return [name, role, mode, row.querySelector('[data-route]').value].join('|');
        });
        text.value = lines.join('\n');
        add.disabled = entries.length >= maxSteps;
        document.getElementById('stepCount').textContent = '已配置 ' + entries.length + ' / ' + maxSteps + ' 个节点';
    }

    function append(name = '', role = '', mode = 'ANY', route = 'BOTH') {
        const row = template.content.firstElementChild.cloneNode(true);
        row.querySelector('input').value = name;
        row.querySelector('select').value = role;
        row.querySelector('[data-mode]').value = mode;
        row.querySelector('[data-route]').value = route;
        rows.append(row);
        row.querySelectorAll('select').forEach(FlowUI.enhanceSelect);
        return row;
    }

    initial.forEach(parts => append(...parts));
    if (!rows.children.length) append();
    add.addEventListener('click', () => {
        if (rows.children.length >= maxSteps) return;
        const row = append();
        sync();
        row.querySelector('input').focus();
    });
    rows.addEventListener('click', event => {
        const btn = event.target.closest('button');
        if (!btn || btn.disabled) return;
        const row = btn.closest('.step-row');
        if (btn.hasAttribute('data-remove')) {
            const target = row.nextElementSibling || row.previousElementSibling;
            row.querySelectorAll('select').forEach(s => s.tomselect?.destroy());
            row.remove();
            target.querySelector('input').focus();
        } else {
            if (btn.dataset.move === '-1') row.previousElementSibling.before(row);
            else row.nextElementSibling.after(row);
            row.querySelector('input').focus();
        }
        sync();
    });
    rows.addEventListener('input', sync);
    rows.addEventListener('change', sync);
    text.form.addEventListener('submit', sync);
    sync();
    text.required = false;
    document.getElementById('textConfig').hidden = true;
    const trial = document.getElementById('trial');
    const result = document.getElementById('trialResult');
    let revision = 0;
    function conditionError(value, routes) {
        if (routes.includes('')) return '';
        if (!value) return routes.some(route => route !== 'BOTH') ? '设置分支节点后需填写加审阈值。' : '';
        if (threshold.inputMode === 'decimal') {
            if (!/^\d{1,10}(\.\d{1,2})?$/.test(value) || Number(value) <= 0) {
                return '请输入大于 0 的金额，整数最多 10 位，小数最多 2 位。';
            }
        } else {
            if (!/^\d{1,5}$/.test(value) || Number(value) <= 0) return '请输入 1 至 99999 之间的整数。';
            const max = Number(threshold.dataset.conditionLimit);
            if (max && Number(value) > max) return '加审阈值不能超过 ' + max + ' ' + threshold.dataset.conditionUnit + '。';
        }
        if (!routes.includes('HIGH')) return '请将至少一个节点设为「仅加审路径」。';
        if (routes.every(route => route === 'HIGH')) return '常规路径至少需要一个通用节点或仅常规路径节点。';
        return '';
    }
    function resetTrial() {
        revision++;
        result.replaceChildren();
        const hasThreshold = !!threshold.value.trim();
        document.getElementById('trialCondition').hidden = !hasThreshold;
        const routes = Array.from(rows.querySelectorAll('[data-route]'), select => select.value);
        const error = conditionError(threshold.value.trim(), routes);
        threshold.setCustomValidity(error);
        threshold.dispatchEvent(new Event('validitychange', {bubbles: true}));
        const hint = error || (hasThreshold && !routes.includes('')
            ? '达到阈值走加审路径，否则走常规路径。两条路径均经过通用节点。' : '');
        thresholdHint.hidden = !hint || (!!error && threshold.classList.contains('is-invalid'));
        if (thresholdHint.textContent !== hint) thresholdHint.textContent = hint;
    }
    resetTrial();
    // 字段错误出现后隐藏相同的辅助说明，直到下一次修改。
    threshold.addEventListener('invalid', () => { thresholdHint.hidden = true; });
    threshold.addEventListener('blur', event => {
        if (threshold.value && !threshold.validity.valid && !event.relatedTarget?.matches('button[type=submit]')) {
            thresholdHint.hidden = true;
        }
    });
    text.form.addEventListener('input', resetTrial);
    text.form.addEventListener('change', resetTrial);
    rows.addEventListener('click', e => { if (e.target.closest('button')) resetTrial(); });
    add.addEventListener('click', resetTrial);
    trial.addEventListener('click', async () => {
        sync();
        if (!text.form.reportValidity()) return;
        const revisionAtStart = revision;
        trial.disabled = true;
        result.textContent = '正在试算…';
        try {
            const response = await fetch(text.form.action + '/trial', { signal, method: 'POST', body: new FormData(text.form) });
            const data = await response.json();
            if (revision !== revisionAtStart) return;
            result.classList.toggle('field-error', !response.ok);
            if (!response.ok) {
                result.textContent = data.error || '请检查流程配置';
                return;
            }
            result.textContent = data.explanation;
            const list = document.createElement('ol');
            data.nodes.forEach(name => {
                const li = document.createElement('li');
                li.textContent = name;
                list.append(li);
            });
            result.append(list);
        } catch {
            if (revision === revisionAtStart) result.textContent = '暂时无法试算，请稍后重试。';
        } finally {
            trial.disabled = false;
        }
    });
    document.getElementById('stepEditor').hidden = false;
});
