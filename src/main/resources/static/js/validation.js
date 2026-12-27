// 保留 HTML 约束和服务端校验。浏览器报告错误时，在字段下方显示中文提示。
(() => {
    'use strict';

    const errors = new WeakMap();
    let sequence = 0;
    let firstInvalid;

    function repeatsCurrentPassword(field) {
        return field.name === 'newPassword' && field.value.trim() !== ''
            && field.value === field.form?.elements.currentPassword?.value;
    }

    function message(field) {
        const state = field.validity;
        const label = field.getAttribute('aria-label') || field.labels?.[0]?.textContent.replace(/\s*\*\s*$/, '').trim()
            || field.tomselect?.control.getAttribute('aria-label') || '此项';
        if (state.customError) return field.validationMessage;
        if (field.dataset.requiredMessage && !field.value.trim()) return field.dataset.requiredMessage;
        if (state.valueMissing || (field.required && !field.value.trim())) {
            if (field.name === 'confirmPassword') return '请再次输入密码';
            if (field.name === 'amount') return '请输入金额';
            if (field.matches('select')) return '请选择' + label;
            return (field.matches('textarea') ? '请填写' : '请输入') + label;
        }
        if (repeatsCurrentPassword(field)) return '新密码不能与原密码相同';
        if (state.typeMismatch) return '请输入正确的邮箱地址';
        if (state.patternMismatch) return field.dataset.patternMessage || '请检查' + label + '的格式';
        if (state.tooShort || (field.value && field.minLength > field.value.length)) {
            return label + '至少需要 ' + field.minLength + ' 个字符';
        }
        if (field.name === 'confirmPassword') {
            const { newPassword, password } = field.form.elements;
            if (field.value !== (newPassword || password).value) return '两次输入的密码不一致';
        }
        return state.valid ? '' : '请检查' + label + '的格式';
    }

    function show(field, text) {
        const target = field.tomselect?.focus_node || field;
        let error = errors.get(field);
        if (!error && !text && !field.classList.contains('is-invalid')) return;
        if (!error) {
            const group = field.closest('.form-field, .decision-note');
            error = group?.querySelector('.field-error') || document.createElement('p');
            error.className = 'field-error';
            if (field.matches('.step-row select')) error.classList.add('role-error');
            error.id ||= 'field-error-' + (++sequence);
            if (!error.isConnected) {
                if (group) group.insertBefore(error, group.querySelector(':scope > .field-hint'));
                else (field.closest('.step-row') || field.parentElement).append(error);
            }
            target.setAttribute('aria-describedby', [target.getAttribute('aria-describedby'), error.id].filter(Boolean).join(' '));
            errors.set(field, error);
        }
        error.textContent = text;
        error.hidden = !text;
        field.classList.toggle('is-invalid', !!text);
        target.setAttribute('aria-invalid', String(!!text));
    }

    function report(field) {
        show(field, message(field));
        if (firstInvalid) return;
        firstInvalid = field;
        const active = document.activeElement;
        setTimeout(() => {
            const target = firstInvalid.tomselect?.focus_node || firstInvalid;
            firstInvalid = null;
            if (target.isConnected && document.activeElement === active) target.focus();
        });
    }

    document.addEventListener('invalid', event => {
        event.preventDefault();
        report(event.target);
    }, true);

    // 空白、重复密码等跨字段规则在原生约束通过后再检查。
    document.addEventListener('submit', event => {
        const form = event.target;
        if (event.submitter?.formNoValidate || form.noValidate || form.method === 'dialog') return;
        // 按本次提交的操作校验，避免上次退回或驳回的必填状态阻止通过。
        if (form.hasAttribute('data-decision-form')) {
            const comment = form.elements.comment;
            comment.dataset.requiredMessage = event.submitter?.dataset.commentRequired || '';
            if (!comment.dataset.requiredMessage) show(comment, '');
        }
        for (const field of form.querySelectorAll('input, select, textarea')) {
            if (!field.willValidate || !message(field)) continue;
            event.preventDefault();
            event.stopPropagation();
            report(field);
        }
    }, true);

    function refresh(event) {
        const field = event.target;
        if (!field.form || !field.matches('input, textarea, select')) return;
        if (!field.willValidate) {
            // 手填金额切为自动合计等场景，不再沿用原字段的报错。
            if (event.type === 'change' || event.type === 'validitychange') show(field, '');
            return;
        }
        const leftField = event.type === 'focusout' && field.value && !event.relatedTarget?.matches('button[type=submit]');
        const invalidDate = event.type === 'validitychange' && field.closest('.date-control')
            && field.value.length === 10 && !field.validity.valid;
        if (errors.has(field) || field.classList.contains('is-invalid') || leftField || invalidDate
                || repeatsCurrentPassword(field)) {
            show(field, message(field));
        }
        const { newPassword, confirmPassword: confirm } = field.form.elements;
        if (field.name === 'currentPassword' && newPassword
                && (errors.has(newPassword) || repeatsCurrentPassword(newPassword))) {
            show(newPassword, message(newPassword));
        }
        if (confirm && confirm !== field && errors.has(confirm)) show(confirm, message(confirm));
    }
    for (const event of ['input', 'change', 'focusout', 'validitychange']) {
        document.addEventListener(event, refresh);
    }
})();
