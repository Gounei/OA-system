// 站内导航沿用服务端的 HTML 和权限判断。页面脚本只加载一次，每次进入都创建独立作用域。
const FlowPage = (() => {
    'use strict';

    // 首次绘制前恢复侧栏，避免先展开再收起。
    try {
        if (matchMedia('(min-width: 961px)').matches && sessionStorage.getItem('flowoa.nav') === 'folded') {
            document.documentElement.classList.add('sidebar-folded');
        }
    } catch { /* 使用默认布局 */ }

    const modules = new Map();
    const loaded = new Map();
    const styles = new Map();
    let page;
    let pending;

    function register(name, init) {
        if (!modules.has(name)) modules.set(name, []);
        modules.get(name).push(init);
    }

    function mount(scripts, context = {}) {
        const controller = new AbortController();
        const {signal} = controller;
        const hooks = page = {controller, leave: [], pop: []};
        const scope = {
            signal, context,
            navigate: (url, options) => signal.aborted ? Promise.resolve(false) : navigate(url, options),
            replace(url, state) {
                if (!signal.aborted && history.state?.flowIndex === index) replace(url, state);
            },
            push(url, state) {
                if (signal.aborted || pending?.writing) return;
                pending?.controller.abort();
                push(url, state);
            },
            cleanup: fn => signal.addEventListener('abort', fn, {once: true}),
            beforeLeave: fn => hooks.leave.push(fn),
            onPop: fn => hooks.pop.push(fn)
        };
        for (const path of scripts) {
            const name = path.match(/^\/js\/([\w-]+?)(?:-[0-9a-f]{32})?\.js$/)?.[1];
            for (const init of modules.get(name) || []) init(scope);
        }
    }

    // 仅加载布局声明的同源静态文件，不执行正文中的脚本或内联脚本。
    function scriptsOf(doc) {
        return [...doc.querySelectorAll('body > script[src]')].map(s => s.getAttribute('src'))
            .filter(src => /^\/(js|webjars)\/[\w./-]+\.js$/.test(src) && !src.includes('..'));
    }

    function assetsOf(doc) {
        return [...doc.querySelectorAll('head > link[rel=stylesheet], body > link[rel=stylesheet]')];
    }

    function load(path, node) {
        if (!loaded.has(path)) {
            loaded.set(path, new Promise((resolve, reject) => {
                const timer = setTimeout(() => node.onerror(), 20000);
                node.onload = () => { clearTimeout(timer); resolve(); };
                node.onerror = () => {
                    clearTimeout(timer);
                    loaded.delete(path);
                    styles.delete(path);
                    node.remove();
                    reject(new Error('资源加载失败 ' + path));
                };
                // 插件样式排在业务覆盖样式之前，确保首次导航加载与整页打开的样式顺序一致。
                const before = node.tagName === 'LINK' && path.startsWith('/webjars/tom-select/')
                    ? document.head.querySelector('link[href^="/css/"]') : null;
                document.head.insertBefore(node, before);
            }));
        }
        return loaded.get(path);
    }

    async function prepare(doc, scripts) {
        const active = new Set();
        const requests = [];
        for (const node of assetsOf(doc)) {
            const path = node.getAttribute('href');
            if (!/^\/(css|webjars)\/[\w./-]+\.css$/.test(path) || path.includes('..')) continue;
            active.add(path);
            if (!loaded.has(path)) {
                const link = document.createElement('link');
                link.rel = 'stylesheet';
                link.href = path;
                link.media = 'not all';
                styles.set(path, link);
                load(path, link);
            }
            requests.push(loaded.get(path));
        }
        for (const path of scripts) {
            if (!loaded.has(path)) {
                const script = document.createElement('script');
                script.async = false;
                script.src = path;
                load(path, script);
            }
            requests.push(loaded.get(path));
        }
        await Promise.all(requests);
        return active;
    }

    // 导航项和角标来自本次响应。保留相同的节点、输入焦点、折叠状态和侧栏滚动位置。
    function sync(current, next) {
        if (current.isEqualNode(next)) return;
        if (current.nodeName !== next.nodeName) {
            current.replaceWith(next);
            return;
        }
        if (current.nodeType !== Node.ELEMENT_NODE) {
            current.nodeValue = next.nodeValue;
            return;
        }
        for (const name of current.getAttributeNames()) {
            if (!next.hasAttribute(name)) current.removeAttribute(name);
        }
        for (const name of next.getAttributeNames()) {
            if (current.getAttribute(name) !== next.getAttribute(name)) current.setAttribute(name, next.getAttribute(name));
        }
        if (current instanceof HTMLInputElement) current.value = next.value;
        if (current.childNodes.length !== next.childNodes.length) {
            current.replaceChildren(...next.childNodes);
        } else {
            [...next.childNodes].forEach((node, i) => sync(current.childNodes[i], node));
        }
    }

    function render(doc, active) {
        page.controller.abort();
        document.getElementById('confirmDialog')?.close('cancel');
        document.getElementById('noticeReader')?.remove();
        document.querySelector('.toast-stack')?.remove();
        const reader = doc.getElementById('noticeReader');
        if (reader) document.body.append(reader);
        for (const [path, link] of styles) {
            const media = active.has(path) ? 'all' : 'not all';
            if ((link.media || 'all') !== media) link.media = media;
        }
        document.title = doc.title;
        const folded = document.body.classList.contains('sidebar-folded');
        document.body.className = doc.body.className;
        if (folded) document.body.classList.add('sidebar-folded');
        for (const selector of ['#sidebar', '.topbar']) {
            sync(document.querySelector(selector), doc.querySelector(selector));
        }
        // isEqualNode 只比较 HTML 属性，输入框中尚未提交的文字可能与本次查询不同。
        const search = document.getElementById('requestSearch');
        if (search && search.value !== search.defaultValue) search.value = search.defaultValue;
        const dock = document.querySelector('.mobile-dock');
        const next = doc.querySelector('.mobile-dock');
        if (next && dock) sync(dock, next);
        else if (next) document.querySelector('.main-area').before(next);
        else dock?.remove();
        document.querySelector('.main-area > main').replaceWith(doc.querySelector('.main-area > main'));
    }

    // 每条浏览记录只保留位置，不缓存 HTML、消息、表单值或权限数据。
    const positions = new Map();
    let index = history.state?.flowIndex ?? 0;
    let current = new URL(location.href);
    function remember() {
        positions.set(index, [scrollX, scrollY]);
        if (positions.size > 150) positions.delete(positions.keys().next().value);
    }

    function push(url, state = {}) {
        remember();
        // 按后退后网络响应尚未抵达时，当前浏览记录和当前视图可能不同。
        const next = (history.state?.flowIndex ?? index) + 1;
        history.pushState({...state, flowIndex: next}, '', url);
        index = next;
        current = new URL(location.href);
    }

    function replace(url, state = history.state) {
        history.replaceState({...state, flowIndex: index}, '', url);
        current = new URL(location.href);
    }

    function position(url, coords, focus) {
        let anchor;
        try { anchor = document.getElementById(decodeURIComponent(url.hash.slice(1))); } catch { /* 忽略损坏的锚点 */ }
        if (focus) {
            const main = document.querySelector('.main-area > main');
            if (!main.hasAttribute('tabindex')) main.tabIndex = -1;
            main.focus({preventScroll: true});
        }
        if (coords) window.scrollTo({left: coords[0], top: coords[1], behavior: 'instant'});
        else if (anchor) anchor.scrollIntoView();
        else window.scrollTo(0, 0);
    }

    function internal(url) {
        return url.origin === location.origin && !/^\/(login|logout|oauth2|sso|api|error|403|webjars|css|js|img)(\/|$)/.test(url.pathname)
            && !url.pathname.includes('/files/');
    }

    // 一个写入请求只能提交一次。后续读取可以取消之前的读取，决不自动重放 POST。
    async function navigate(href, options = {}) {
        const {form, body, pop, context} = options;
        const url = new URL(href, location.href);
        const allowed = () => page.leave.every(fn => fn({url, form, context}) !== false);
        if (pending?.writing || !allowed()) return false;
        pending?.controller.abort();
        const job = pending = {controller: new AbortController(), writing: !!body};
        const {signal} = job.controller;
        const timeout = setTimeout(() => job.controller.abort(new DOMException('请求超时', 'TimeoutError')),
            form?.enctype === 'multipart/form-data' ? 120000 : 30000);
        const main = document.querySelector('.main-area > main');
        main.setAttribute('aria-busy', 'true');
        document.documentElement.classList.add('navigating');
        try {
            const response = await fetch(url, {
                signal, mode: 'same-origin', method: body ? 'POST' : 'GET', body, cache: 'no-store',
                headers: {Accept: 'text/html', ...(context?.queue && {'X-Flow-Preview': 'true'})}
            });
            signal.throwIfAborted();
            const target = response.redirected ? new URL(response.url) : url;
            if (!internal(target)) {
                if (target.origin === location.origin) location.assign(target);
                return false;
            }
            if (!response.headers.get('Content-Type')?.includes('text/html')) throw new Error('非页面响应');
            const doc = new DOMParser().parseFromString(await response.text(), 'text/html');
            if (signal.aborted) return false;
            const actor = doc.getElementById('sidebar')?.dataset.actor;
            if (actor && actor !== document.getElementById('sidebar').dataset.actor) {
                location.replace('/dashboard');
                return false;
            }
            // 会话过期、权限被收回时退出旧工作空间，不展示过期账号信息。
            if (response.status === 403 && !actor) {
                location.replace('/403');
                return false;
            }
            if (!actor || !doc.querySelector('.main-area > main') || !doc.querySelector('.topbar')) {
                if (!body && response.status < 500) location.assign(target);
                else if (response.status === 404) location.replace('/dashboard');
                else throw new Error('页面响应不完整');
                return false;
            }
            const scripts = scriptsOf(doc);
            const active = await prepare(doc, scripts);
            if (signal.aborted || !allowed()) return false;
            const same = current.pathname === target.pathname && current.search === target.search;
            const preserve = options.preserveScroll ?? (same && !target.hash);
            const coords = pop ? positions.get(pop.index) : preserve ? [scrollX, scrollY] : null;
            if (pop) {
                index = pop.index;
                replace(target);
            } else if (body && !response.redirected) {
                // 校验未通过时继续使用表单的 GET 地址，刷新也不会重放提交。
                replace(current);
            } else if (options.replace || same && target.hash === current.hash) replace(target, {});
            else push(target);
            render(doc, active);
            mount(scripts, context);
            const autofocus = document.querySelector('main [autofocus]:not(dialog *)');
            if (autofocus) autofocus.focus();
            else position(target, coords, !document.activeElement.closest('input, textarea, button, select, [contenteditable]'));
            return true;
        } catch (error) {
            if (!signal.aborted || signal.reason?.name === 'TimeoutError') {
                console.error('页面更新失败', error);
                FlowUI.notify(body ? '暂时无法确认提交结果，请先核对记录，避免重复提交。' : '页面加载失败，请重试。', true);
            }
            return false;
        } finally {
            clearTimeout(timeout);
            if (pending === job) {
                pending = null;
                main.removeAttribute('aria-busy');
                document.documentElement.classList.remove('navigating');
            }
        }
    }

    function click(event) {
        if (event.defaultPrevented || event.button || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
        const link = event.target.closest('a[href]');
        if (!link || link.matches('[download],[data-native-nav]') || link.target && link.target !== '_self') return;
        const url = new URL(link.href, location.href);
        if (!internal(url)) return;
        event.preventDefault();
        if (pending?.writing) return;
        if (url.hash && url.pathname === current.pathname && url.search === current.search) {
            pending?.controller.abort();
            if (url.href !== current.href) push(url);
            position(url);
            return;
        }
        navigate(url);
    }

    async function submit(event) {
        const form = event.target;
        const button = event.submitter;
        if (event.defaultPrevented || form.hasAttribute('data-native-nav')
                || form.getAttribute('target') || button?.hasAttribute('formtarget')) return;
        const method = (button?.getAttribute('formmethod') || form.getAttribute('method') || 'get').toLowerCase();
        if (!['post', 'get'].includes(method)) return;
        const url = new URL(button?.getAttribute('formaction') || form.getAttribute('action') || location.href, location.href);
        if (!internal(url)) return;
        event.preventDefault();
        if (pending?.writing) return;
        const data = new FormData(form, button || undefined);
        if (method === 'get') {
            url.search = new URLSearchParams(data);
            return navigate(url, {form});
        }
        const body = form.enctype === 'multipart/form-data' ? data : new URLSearchParams(data);
        form.setAttribute('aria-busy', 'true');
        if (button) button.disabled = true;
        try {
            await navigate(url, {form, body});
        } finally {
            form.removeAttribute('aria-busy');
            if (button) button.disabled = false;
        }
    }

    let reverting = false;
    async function back() {
        if (reverting) { reverting = false; return; }
        const url = new URL(location.href);
        const destination = history.state?.flowIndex;
        if (destination == null) return replace(url);
        remember();
        const previous = current;
        const local = previous.pathname === url.pathname && previous.search === url.search;
        if (!pending?.writing && (local || page.pop.some(fn => fn(url) === true))) {
            pending?.controller.abort();
            index = destination;
            current = url;
            if (local) position(url, positions.get(index));
            return;
        }
        const applied = await navigate(url, {pop: {index: destination}});
        if (!applied && (!pending || pending.writing) && location.href === url.href && index !== destination) {
            reverting = true;
            history.go(index - destination);
        }
    }

    document.addEventListener('DOMContentLoaded', () => {
        const scripts = scriptsOf(document);
        for (const path of scripts) loaded.set(path, Promise.resolve());
        for (const link of assetsOf(document)) {
            const path = link.getAttribute('href');
            styles.set(path, link);
            loaded.set(path, Promise.resolve());
        }
        history.scrollRestoration = 'manual';
        replace(location.href);
        mount(scripts);
        window.addEventListener('click', click);
        window.addEventListener('submit', submit);
        window.addEventListener('popstate', back);
    }, {once: true});
    return {register, navigate};
})();
