'use strict';

// 便签只展示系统发送的结构化数据。最终操作沿用审批中心的校验、并发保护和审计。
function createApprovalCards({root, $, node, api, sync, message, signal}) {
    const dialog = $('chatDecision');
    const form = dialog.querySelector('form');
    const remark = $('chatComment'), error = $('chatDecisionError');
    const cancel = form.querySelector('[type=button]'), submit = form.querySelector('[type=submit]');
    let action, submitting = false;

    function decide(card, decision) {
        if (submitting || dialog.open) return;
        const reject = decision === 'reject';
        action = {task: card.taskId, applicationId: card.applicationId, decision};
        $('chatDecisionTitle').textContent = reject ? '驳回申请' : '同意申请';
        $('chatDecisionSubject').textContent = card.applicant + ' · ' + card.title;
        remark.value = error.textContent = '';
        remark.required = reject;
        remark.placeholder = reject ? '说明需要修改的内容' : '选填';
        submit.textContent = reject ? '确认驳回' : '确认同意';
        submit.className = reject ? 'btn btn-danger-solid' : 'btn btn-primary';
        dialog.showModal();
        remark.focus();
    }

    cancel.onclick = () => dialog.close();
    dialog.oncancel = event => { if (submitting) event.preventDefault(); };
    remark.oninput = () => { error.textContent = ''; };
    form.onsubmit = async event => {
        event.preventDefault();
        if (!action || submitting) return;
        const comment = remark.value.trim();
        if (remark.required && !comment) {
            error.textContent = '请填写驳回原因';
            remark.focus();
            return;
        }
        submitting = cancel.disabled = submit.disabled = remark.readOnly = true;
        const {task, applicationId, decision} = action;
        try {
            const response = await api('/approvals/tasks/' + task + '/decide?inline=true',
                {applicationId, decision, comment}, signal);
            if (response?.next !== 'advance') throw new Error('请核对最新审批状态');
            dialog.close();
        } catch (e) {
            if (!signal.aborted) error.textContent = message(e, '提交失败，请核对最新审批状态');
        } finally {
            submitting = cancel.disabled = submit.disabled = remark.readOnly = false;
            if (!signal.aborted) sync();
        }
    };

    function render(row, card) {
        const pending = card.status === 'PENDING';
        row.classList.add('approval-line');
        const note = node('article', '', 'bubble approval-result');
        note.dataset.state = card.status;
        const bar = node('div', '', 'approval-bar');
        bar.append(node('strong', card.label), node('span', card.step));
        const content = node('div', '', 'approval-content');
        const title = pending ? card.applicant + '提交的' + card.category : card.title;
        content.append(node('strong', title));
        const fields = node('dl');
        function field(label, value) {
            if (value) fields.append(node('dt', label), node('dd', value));
        }
        if (pending && card.title !== card.category) field('申请名称', card.title);
        if (!pending && card.category !== card.title) field('申请类型', card.category);
        for (const item of card.fields) field(item.label, item.value);
        field(card.category === '请假申请' ? '请假事由' : '申请事由', card.reason);
        field(card.status === 'REJECTED' ? '驳回原因' : '审批意见', card.comment);
        if (fields.childElementCount) content.append(fields);
        if (card.canOpen) {
            const detail = node('a', '查看详情', 'panel-link');
            detail.href = '/applications/' + card.applicationId;
            content.append(detail);
        }
        note.append(bar, content);
        if (pending && card.taskId) {
            const actions = node('div', '', 'approval-actions');
            for (const [value, text] of [['reject', '驳回'], ['approve', '同意']]) {
                const button = node('button', text);
                button.type = 'button';
                button.value = value;
                button.onclick = () => decide(card, value);
                actions.append(button);
            }
            note.append(actions);
        }
        row.append($('approvalAvatar').content.cloneNode(true), note);
    }

    // 审批状态会就地改变。仅在有待办关闭或已读被清理时，复核当前会话已加载的卡片。
    async function reconcile(previous, next, lineNode) {
        if (!previous) return;
        const cleared = !next || next.total < previous.total;
        if (!cleared && previous.closed === next.closed) return;
        const rows = [...root.querySelectorAll('.approval-line')].filter(row =>
            cleared || row.querySelector('[data-state="PENDING"]'));
        const ids = [...new Set(rows.map(row => row.dataset.messageId))];
        for (let i = 0; i < ids.length; i += 40) {
            const batch = ids.slice(i, i + 40);
            const updates = await api('/api/chat/approvals/cards?ids=' + batch.join(','));
            const changes = new Map(updates.lines.map(line => [String(line.id), line]));
            for (const row of rows) {
                const id = row.dataset.messageId;
                if (!batch.includes(id)) continue;
                const latest = changes.get(id);
                if (!latest) row.remove();
                else if (latest.result.status !== row.querySelector('.approval-result').dataset.state) {
                    row.replaceWith(lineNode(latest, row.classList.contains('is-located')));
                }
            }
        }
    }

    return {render, reconcile, close: () => dialog.close()};
}
