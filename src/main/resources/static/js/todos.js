FlowPage.register('todos', () => {
    const sort = document.getElementById('todoSort');
    sort.addEventListener('change', () => sort.form.requestSubmit());
    document.querySelectorAll('.todo-quick').forEach(row => {
        row.addEventListener('toggle', () => {
            if (!row.open) return;
            document.querySelectorAll('.todo-quick[open]').forEach(other => {
                if (other !== row) other.open = false;
            });
            const target = row.offsetHeight <= innerHeight - 140 ? row : row.querySelector('summary');
            target.scrollIntoView({block: 'nearest'});
        });
        row.addEventListener('keydown', event => {
            if (event.key !== 'Escape') return;
            row.open = false;
            row.querySelector('summary').focus();
        });
    });
});
