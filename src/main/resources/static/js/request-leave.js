'use strict';
FlowPage.register('request-leave', ({signal, beforeLeave, navigate}) => {
    const form = document.querySelector('form[data-confirm-leave]');
    const room = form.elements.roomId;
    // 普通申请和专用预约表单始终保护。日历中只有使用会议室才进入预约模式。
    const always = !room || form.elements.roomOnly?.value === 'true' || !!form.elements.previousId?.value || !!room.value;
    // 只在离开时比较表单，不把申请内容或附件写进浏览器存储。
    function snapshot() {
        const values = new FormData(form);
        // 忙闲查询会禁用已选的冲突项，FormData 会跳过它。这里比较实际选择。
        if (room) {
            values.delete('roomId');
            values.append('roomId', room.value);
        }
        return JSON.stringify([...values].map(([name, value]) =>
            [name, value instanceof File ? [value.name, value.size] : value]));
    }
    const initial = snapshot();
    const dirty = () => (always || !!room.value) && (form.dataset.unsaved === 'true' || initial !== snapshot());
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
