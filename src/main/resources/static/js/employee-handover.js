(() => {
    'use strict';
    const enabled = document.querySelector('input[type="checkbox"][name="enabled"]');
    const caption = document.querySelector('[data-employee-state]');
    const section = document.querySelector('[data-handover]');
    const form = section?.closest('form');
    const action = section?.querySelector('#calendarAction');
    const successor = section?.querySelector('#successorId');
    const disableHint = document.querySelector('[data-disable-impact]');
    const roleHint = document.querySelector('[data-role-impact]');
    const role = document.getElementById('role');
    const initialRole = role?.value;
    const passwordHint = document.querySelector('[data-password-impact]');
    if (passwordHint) {
        const password = document.getElementById('password');
        password.addEventListener('input', () => { passwordHint.hidden = !password.value.trim(); });
    }

    function syncRole() {
        if (!roleHint) return;
        const scope = role.selectedOptions[0]?.dataset.scope;
        const editing = enabled.form.elements.expectedEnabled;
        roleHint.hidden = !scope || role.value === (editing ? initialRole : 'EMPLOYEE');
        if (!roleHint.hidden) {
            const signsOut = editing?.value === 'true' && enabled.checked;
            roleHint.textContent = scope + (signsOut ? '。变更角色后员工需重新登录。' : '。');
        }
    }

    function sync() {
        if (caption && enabled) caption.textContent = enabled.checked ? '启用账号' : '停用账号';
        syncRole();
        if (!section) return;
        const disabling = !enabled || !enabled.checked;
        if (disableHint) disableHint.hidden = !disabling;
        section.hidden = !disabling;
        if (action) {
            const transfer = disabling && action.value === 'transfer';
            action.required = disabling;
            action.disabled = !disabling;
            successor.required = transfer;
            successor.disabled = !transfer;
            successor.closest('[data-successor]').hidden = !transfer;
            // 编辑页隐藏的下拉框不能触发校验或提交旧值。
            action.tomselect?.[disabling ? 'enable' : 'disable']();
            successor.tomselect?.[transfer ? 'enable' : 'disable']();
        }
        if (disabling) {
            form.dataset.action = '停用账号';
            form.dataset.confirm = action?.value === 'cancel'
                ? '停用账号并取消该员工组织的所有未结束会议和共享日程？参与人会收到通知，预订的会议室将释放。'
                : '确认停用账号并按所选方式交接？该员工将无法继续登录。';
        } else {
            delete form.dataset.confirm;
            delete form.dataset.action;
        }
    }

    enabled?.addEventListener('change', sync);
    role?.addEventListener('change', syncRole);
    action?.addEventListener('change', sync);
    sync();
})();
