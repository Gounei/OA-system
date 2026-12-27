'use strict';

// 便签只展示系统发送的结构化数据。最终操作沿用审批中心的校验、并发保护和审计。
function createApprovalCards({root, $, node, api, sync, message, signal}) {
    const dialog = $('chatDecision');
    const form = dialog.querySelector('form');
    const remark = $('chatComment'), error = $('chatDecisionError');
    const cancel = form.querySelector('[type=button]'), submit = form.querySelector('[type=submit]');
    let action, submitting = false;
    let expiryTimer, nextExpiry = Infinity;

    function close() {
        dialog.close();
        clearTimeout(expiryTimer);
        nextExpiry = Infinity;
    }

    // 每个会话只设一个最近时点。跨过会议开始或原会议结束时立即收起快捷操作，
    // 网络恢复后由服务端给出失效原因，避免在后台标签页或断流期间留着旧的同意按钮。
    function checkAt(deadline) {
        if (deadline >= nextExpiry) return;
        nextExpiry = deadline;
        clearTimeout(expiryTimer);
        expiryTimer = setTimeout(() => {
            nextExpiry = Infinity;
            for (const row of root.querySelectorAll('[data-approve-until]')) {
                const time = Number(row.dataset.approveUntil);
                if (time > Date.now()) checkAt(time);
                else {
                    row.querySelector('.approval-actions')?.remove();
                    row.querySelector('.approval-bar strong').textContent = '预约失效';
                    if (dialog.open && !submitting && action?.id === row.dataset.messageId) dialog.close();
                }
            }
            sync();
        }, Math.min(2147483647, deadline - Date.now()));
    }

    function decide(row, card, decision) {
        if (submitting || dialog.open) return;
        if (card.approveUntil && card.approveUntil <= Date.now()) return sync();
        const reject = decision === 'reject';
        action = {id: row.dataset.messageId, task: card.taskId, applicationId: card.applicationId,
            deadline: card.approveUntil, decision};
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
        if (action.deadline && action.deadline <= Date.now()) {
            dialog.close();
            return sync();
        }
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
        const expired = card.approveUntil && card.approveUntil <= Date.now();
        row.classList.add('approval-line');
        const note = node('article', '', 'bubble approval-result');
        note.dataset.state = card.status;
        const bar = node('div', '', 'approval-bar');
        bar.append(node('strong', expired ? '预约失效' : card.label), node('span', card.step));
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
        field('预约状态', card.holdError);
        if (fields.childElementCount) content.append(fields);
        if (card.canOpen) {
            const detail = node('a', card.holdError ? '查看详情并处理' : '查看详情', 'panel-link');
            detail.href = '/applications/' + card.applicationId;
            content.append(detail);
        }
        note.append(bar, content);
        if (card.approveUntil) {
            row.dataset.approveUntil = card.approveUntil;
            if (!expired) checkAt(card.approveUntil);
        }
        if (pending && card.taskId && !expired) {
            const actions = node('div', '', 'approval-actions');
            for (const [value, text] of [['reject', '驳回'], ['approve', '同意']]) {
                const button = node('button', text);
                button.type = 'button';
                button.value = value;
                button.onclick = () => decide(row, card, value);
                actions.append(button);
            }
            note.append(actions);
        }
        row.append($('approvalAvatar').content.cloneNode(true), note);
    }

    // 数量不变也可能发生了清理后又收信或催办换卡。正常尾部追加不重取历史；
    // 仍在预留的会议单需复核原会议是否变更，其他卡片仅在关闭或替换时查询。
    async function reconcile(previous, next, lineNode, incoming) {
        if (!previous) return;
        const added = incoming?.filter(line => line.id > previous.latest).length;
        const changed = !next || next.total < previous.total ||
            (next.latest !== previous.latest && (!added || next.total - previous.total !== added));
        const closed = previous.closed !== next?.closed;
        // 催办只更换提醒，不打断同一审批任务上正在输入的意见。
        if (dialog.open && action) {
            const replacement = incoming?.find(line => line.result?.taskId === action.task);
            if (replacement) action.id = String(replacement.id);
        }
        const rows = [...root.querySelectorAll('.approval-line')].filter(row =>
            changed || row.dataset.approveUntil || (closed && row.querySelector('[data-state="PENDING"]')));
        const ids = [...new Set(rows.map(row => row.dataset.messageId))];
        for (let i = 0; i < ids.length; i += 40) {
            const batch = ids.slice(i, i + 40);
            const updates = next ? await api('/api/chat/approvals/cards?ids=' + batch.join(',')) : {lines: []};
            const changes = new Map(updates.lines.map(line => [String(line.id), line]));
            for (const row of rows) {
                const id = row.dataset.messageId;
                if (!batch.includes(id)) continue;
                const latest = changes.get(id);
                if (dialog.open && !submitting && action?.id === id && !latest?.result.taskId) dialog.close();
                if (!latest) {
                    const marker = row.previousElementSibling;
                    if (marker?.classList.contains('unread-divider')) marker.remove();
                    const time = row.previousElementSibling;
                    if (time?.classList.contains('line-time') && !row.nextElementSibling?.dataset.messageId) time.remove();
                    row.remove();
                } else if (latest.result.status !== row.querySelector('.approval-result').dataset.state ||
                        (row.dataset.approveUntil && latest.result.holdError)) {
                    row.replaceWith(lineNode(latest, row.classList.contains('is-located')));
                }
            }
        }
        return changed || closed;
    }

    return {render, reconcile, close};
}
