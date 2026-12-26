FlowPage.register('notifications', ({signal}) => {
    const batch = document.getElementById('mailBatch');
    if (!batch) return;

    const all = document.getElementById('selectUnread');
    const action = batch.querySelector('button');
    const selected = document.getElementById('mailSelected');
    const items = Array.from(batch.elements).filter(field => field.name === 'ids');

    function refresh() {
        const count = items.filter(item => item.checked).length;
        all.checked = count === items.length;
        all.indeterminate = count > 0 && count < items.length;
        action.disabled = count === 0;
        selected.textContent = count ? '已选 ' + count + ' 条' : '';
    }

    all.closest('label').hidden = false;
    all.addEventListener('change', () => {
        items.forEach(item => { item.checked = all.checked; });
        refresh();
    });
    items.forEach(item => item.addEventListener('change', refresh));
    window.addEventListener('pageshow', refresh, {signal});
    refresh();
});
