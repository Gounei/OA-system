FlowPage.register('security', ({signal, beforeLeave}) => {
    const form = document.querySelector('.watermark-setting form');
    const toggle = form.querySelector('[role=switch]');
    let saving = false;
    beforeLeave(() => !saving);

    form.addEventListener('submit', async event => {
        event.preventDefault();
        if (saving) return;
        saving = true;
        toggle.setAttribute('aria-busy', 'true');
        try {
            const url = new URL(form.action);
            url.searchParams.set('inline', 'true');
            const response = await fetch(url, {
                method: 'POST', signal: AbortSignal.any([signal, AbortSignal.timeout(20000)]), body: new URLSearchParams(new FormData(form)),
                headers: {Accept: 'application/json'}
            });
            if (response.redirected && new URL(response.url).pathname === '/login') {
                location.assign(response.url);
                return;
            }
            if (!response.ok || response.redirected) throw new Error();
            const {actor, enabled} = await response.json();
            if (signal.aborted) return;
            if (String(actor) !== document.getElementById('sidebar').dataset.actor || typeof enabled !== 'boolean') {
                throw new Error();
            }
            form.elements.enabled.value = String(!enabled);
            toggle.setAttribute('aria-checked', String(enabled));
            toggle.firstElementChild.textContent = enabled ? '已开启' : '已关闭';
            FlowUI.notify(enabled ? '已开启全员聊天水印' : '已关闭全员聊天水印');
        } catch {
            if (!signal.aborted) FlowUI.notify('无法确认水印设置，请重新打开安全设置核对。', true);
        } finally {
            saving = false;
            toggle.removeAttribute('aria-busy');
        }
    });
});
