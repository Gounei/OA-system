// 仅增强编辑体验。字段解析失败时保留原文本和服务端校验信息。
(() => {
    'use strict';
    const text = document.getElementById('stepsText');
    const template = document.getElementById('stepTemplate');
    const rows = document.getElementById('stepRows');
    const add = document.getElementById('addStep');
    const enabled = text.form.elements.enabled;
    const maxSteps = 6;
    const initial = text.value.split(/\r?\n/).filter(line => line.trim()).map(line => line.split('|'));
    const roles = Array.from(template.content.querySelector('select').options).map(o => o.value);
    enabled.addEventListener('change', () => {
        document.querySelector('[data-enabled-caption]').textContent =
            enabled.checked ? '启用流程，允许提交该类申请' : '停用流程，暂停接收该类新申请';
    });
    if (initial.length > maxSteps || initial.some(parts =>
        parts.length !== 2 || !parts[1] || !roles.includes(parts[1]) || parts[0].length > 60)) return;

    function sync() {
        const entries = Array.from(rows.children);
        const lines = entries.map((row, index) => {
            const input = row.querySelector('input');
            const name = input.value.trim();
            const role = row.querySelector('select').value;
            input.setCustomValidity(!name ? '请输入节点名称' : name.includes('|') ? '名称中不能包含竖线' : '');
            row.setAttribute('aria-label', '第 ' + (index + 1) + ' 个审批节点');
            row.querySelector('.step-index').textContent = index + 1;
            row.querySelector('[data-move="-1"]').disabled = index === 0;
            row.querySelector('[data-move="1"]').disabled = index === entries.length - 1;
            row.querySelector('[data-remove]').disabled = entries.length === 1;
            return name + '|' + role;
        });
        text.value = lines.join('\n');
        add.disabled = entries.length >= maxSteps;
        document.getElementById('stepCount').textContent = '已配置 ' + entries.length + ' / ' + maxSteps + ' 个节点';
    }

    function append(name = '', role = '') {
        const row = template.content.firstElementChild.cloneNode(true);
        row.querySelector('input').value = name;
        row.querySelector('select').value = role;
        rows.append(row);
        FlowUI.enhanceSelect(row.querySelector('select'));
        return row;
    }

    initial.forEach(([name, role]) => append(name, role));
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
            row.querySelector('select').tomselect?.destroy();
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
    document.getElementById('stepExample').hidden = true;
    document.getElementById('stepEditor').hidden = false;
})();
