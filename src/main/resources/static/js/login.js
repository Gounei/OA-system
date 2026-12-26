(() => {
    const link = document.querySelector('.sso-login[data-login-url]');
    if (!link) return;

    // 保留用户已填写的本地账号和密码，只更新统一认证入口。
    let failures = 0;
    async function checkStatus() {
        try {
            const response = await fetch('/login/sso-status', { cache: 'no-store', signal: AbortSignal.timeout(5000) });
            if (!response.ok) throw new Error();
            const { state } = await response.json();
            failures = 0;
            if (state === 'starting') return setTimeout(checkStatus, 1000);
            if (state !== 'ready') return link.remove();
        } catch {
            if (++failures < 3) return setTimeout(checkStatus, 1500);
            return link.remove();
        }
        const label = link.querySelector('[data-ready-label]');
        const hint = document.querySelector('[data-ready-hint]');
        if (hint) hint.textContent = hint.dataset.readyHint;
        link.href = link.dataset.loginUrl;
        link.removeAttribute('aria-disabled');
        label.textContent = label.dataset.readyLabel;
    }
    checkStatus();
})();
