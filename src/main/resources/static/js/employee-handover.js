'use strict';
FlowPage.register('employee-handover', () => {
    const enabled = document.querySelector('input[type="checkbox"][name="enabled"]');
    const caption = document.querySelector('[data-employee-state]');
    const roleHint = document.querySelector('[data-role-impact]');
    const role = document.getElementById('role');
    const impact = document.querySelector('[data-approval-impact]');

    function syncRole() {
        if (!roleHint || !role) return;
        const scope = role.selectedOptions[0]?.dataset.scope;
        const changed = role.value !== (roleHint.dataset.original || 'EMPLOYEE');
        roleHint.hidden = !scope || !changed;
        if (!roleHint.hidden) {
            const signsOut = roleHint.dataset.enabled === 'true';
            roleHint.textContent = scope + (signsOut ? '。变更角色后员工需重新登录。' : '。');
        }
        if (impact) {
            impact.hidden = !changed;
            const blocked = Number(impact.querySelector('[data-blocked]').dataset.blocked);
            role.form.querySelector('button[type="submit"]').disabled = changed && blocked > 0;
        }
    }

    enabled?.addEventListener('change', () => {
        caption.textContent = enabled.checked ? '启用账号' : '停用账号';
    });
    role?.addEventListener('change', syncRole);
    syncRole();

    const section = document.querySelector('[data-handover]');
    if (!section) return;
    const form = section.closest('form');
    const action = section.querySelector('#calendarAction');
    const successor = section.querySelector('#successorId');
    function syncHandover() {
        if (successor) {
            const transfer = section.dataset.assigned === 'true' || action?.value === 'transfer';
            successor.required = transfer;
            successor.disabled = !transfer;
            successor.closest('[data-successor]').hidden = !transfer;
            successor.tomselect?.[transfer ? 'enable' : 'disable']();
        }
        form.dataset.action = '停用账号';
        if (section.dataset.assigned === 'true') {
            form.dataset.confirm = action?.value === 'cancel'
                ? '停用账号并转交工作？该员工组织的未结束会议和共享日程将取消，预订的会议室将释放。'
                : '停用账号并按上述安排转交工作？该员工将无法登录。';
        } else if (action?.value === 'cancel') {
            form.dataset.confirm = '停用账号并取消该员工组织的所有未结束会议和共享日程？参与人会收到通知，预订的会议室将释放。';
        } else {
            form.dataset.confirm = action?.value === 'transfer'
                ? '停用账号并转交会议和共享日程？该员工将无法登录。'
                : '确认停用账号？该员工将无法登录。';
        }
    }

    action?.addEventListener('change', syncHandover);
    syncHandover();
});
