'use strict';
FlowPage.register('mail', ({signal, cleanup, onPop, beforeLeave, push, replace}) => {
    const app = document.getElementById('mailApp');
    // 异步结果只属于这一次打开的邮箱，不能写到下次进入时的同名控件上。
    const $ = id => app.querySelector('#' + id);
    const workspace = app.querySelector('.mail-workspace');
    const narrow = matchMedia('(max-width: 760px)');
    const folders = {inbox: '收件箱', drafts: '草稿箱', sent: '已发送'};
    const state = {folder: 'inbox', query: '', rows: [], current: null, unread: 0, drafts: 0, total: 0};
    let composer, edits = 0, listRequest = 0, readRequest = 0, refreshTimer, searchTimer, toastTimer, polling;
    let checking = false, seenRevision = 0, pendingCount = 0;
    cleanup(() => {
        listRequest++;
        readRequest++;
        clearInterval(polling);
        clearTimeout(refreshTimer);
        clearTimeout(searchTimer);
        clearTimeout(toastTimer);
    });

    function element(tag, className, text) {
        const e = document.createElement(tag);
        if (className) e.className = className;
        if (text != null) e.textContent = text;
        return e;
    }

    function icon(name) {
        const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
        const use = document.createElementNS(svg.namespaceURI, 'use');
        use.setAttribute('href', '/icons.svg#' + name);
        svg.setAttribute('class', 'icon-sm');
        svg.setAttribute('aria-hidden', 'true');
        svg.append(use);
        return svg;
    }

    function toast(text) {
        if (signal.aborted) return;
        clearTimeout(toastTimer);
        $('mailToast').textContent = text;
        $('mailToast').hidden = false;
        toastTimer = setTimeout(() => $('mailToast').hidden = true, 3500);
    }

    async function request(path, method = 'GET', data) {
        const headers = {Accept: 'application/json'};
        const fallback = path === 'send' ? '暂时无法确认发送结果，请先查看已发送和草稿箱' : '暂时无法连接邮箱，请稍后重试';
        if (method !== 'GET') headers['X-CSRF-TOKEN'] = app.dataset.token;
        const form = data instanceof FormData;
        if (data && !form) headers['Content-Type'] = 'application/json';
        let response;
        try {
            response = await fetch('/api/mail/' + path, {
                method, headers, signal, cache: 'no-store', redirect: 'manual',
                body: data && (form ? data : JSON.stringify(data))
            });
        } catch {
            throw new Error(fallback);
        }
        if (response.type === 'opaqueredirect' || response.status === 401) throw new Error('登录已过期，请重新登录');
        const payload = response.headers.get('content-type')?.includes('application/json')
            ? await response.json().catch(() => null) : null;
        // 标记已读、删除草稿成功时没有正文。其余请求异常时不展示解析错误或网关状态码。
        if (!response.ok || (!payload && method !== 'DELETE' && !path.includes('/seen?'))) {
            const message = typeof payload?.error === 'string' && /[一-龥]/.test(payload.error) ? payload.error : '';
            const error = new Error(message || (response.status === 403 ? '登录已过期，请重新登录' : fallback));
            error.status = response.status;
            throw error;
        }
        return payload;
    }

    function size(bytes) {
        if (bytes < 1024) return bytes + ' B';
        if (bytes < 1048576) return Math.ceil(bytes / 1024) + ' KB';
        return (bytes / 1048576).toFixed(1) + ' MB';
    }

    const formatTime = new Intl.DateTimeFormat('zh-CN', {hour: '2-digit', minute: '2-digit', hour12: false});
    const formatDate = new Intl.DateTimeFormat('zh-CN', {month: 'numeric', day: 'numeric'});
    function date(value, long = false) {
        const d = new Date(value), today = new Date();
        if (isNaN(d)) return '';
        if (long) return d.toLocaleDateString('zh-CN') + ' ' + formatTime.format(d);
        if (d.toDateString() === today.toDateString()) return formatTime.format(d);
        return d.getFullYear() === today.getFullYear() ? formatDate.format(d) : d.toLocaleDateString('zh-CN');
    }

    const name = person => person.name || person.email;
    const names = people => people.map(name).join('、');
    const fullNames = people => people.map(p => name(p) === p.email ? p.email : name(p) + ' <' + p.email + '>').join('，');

    function buildRow(message) {
        const row = element('button', 'mail-row');
        row.dataset.id = message.id;
        row.classList.toggle('unread', !message.seen && state.folder === 'inbox');
        if (state.current?.id === message.id) row.setAttribute('aria-current', 'true');
        const line = element('span', 'mail-line');
        const title = names(state.folder === 'inbox' ? message.from : message.to);
        line.append(element('strong', '', title || (state.folder === 'inbox' ? '未知发件人' : '未填写收件人')));
        if (message.hasAttachment) line.append(icon('clip'));
        line.append(element('time', '', date(message.date)));
        row.append(line, element('span', 'mail-subject', message.subject || '（无主题）'),
            element('span', 'mail-preview', message.preview || (message.hasAttachment ? '[附件]' : '')));
        row.onclick = () => openMail(message);
        return row;
    }

    function renderRows() {
        const rows = state.rows.map(buildRow);
        const active = document.activeElement?.dataset.id;
        $('mailList').replaceChildren(...rows);
        if (active) rows.find(row => row.dataset.id === active)?.focus({preventScroll: true});
    }

    function listed(id) {
        return Array.from($('mailList').children).find(row => row.dataset.id === id);
    }

    function badge(id, count) {
        $(id).textContent = count > 99 ? '99+' : count || '';
    }

    function closeReader() {
        readRequest++;
        state.current = null;
        workspace.classList.remove('reading');
        $('mailReader').hidden = true;
        $('mailWelcome').hidden = false;
        $('mailWelcome').querySelector('p').textContent = state.folder === 'drafts' ? '选择草稿继续编辑' : '选择一封邮件阅读';
        $('mailList').querySelector('[aria-current]')?.removeAttribute('aria-current');
    }

    // 浏览器只记录文件夹和不透明的邮件编号。搜索词、收件地址和草稿内容不进入历史。
    function setRoute(message, overwrite = false) {
        if (signal.aborted || location.pathname !== '/mail') return;
        const params = new URLSearchParams();
        if (state.folder !== 'inbox') params.set('folder', state.folder);
        if (message) params.set('message', message);
        const url = '/mail' + (params.size ? '?' + params : '');
        if (url === location.pathname + location.search) return;
        (overwrite ? replace : push)(url, {mailReader: !!message});
    }

    function restoreRoute(initial = false) {
        const params = new URLSearchParams(location.search);
        const folder = Object.hasOwn(folders, params.get('folder')) ? params.get('folder') : 'inbox';
        const id = params.get('message');
        const message = folder !== 'drafts' && /^[A-Za-z0-9_-]{1,255}$/.test(id || '') ? id : null;
        if (!initial && folder === state.folder) {
            if (message) openMail({id: message}, false, true);
            else closeReader();
            return;
        }
        // 用户在手机直接打开一封邮件时也应能通过系统返回键回到列表。
        const addList = initial && message && narrow.matches && !history.state?.mailReader;
        selectFolder(folder, message, true, addList);
        const contact = params.get('composeTo');
        if (initial && /^[1-9]\d{0,18}$/.test(contact || '')) {
            request('contacts/' + contact).then(person => {
                if (!signal.aborted && !composer.isEditing()) composer.edit({to: [person]});
            }).catch(e => toast(e.message));
        }
    }

    function selectFolder(folder, message = null, restore = false, addList = false) {
        state.folder = folder;
        if (addList) setRoute(null, true);
        setRoute(message, restore && !addList);
        state.query = $('mailSearch').value = '';
        clearTimeout(searchTimer);
        app.querySelectorAll('[data-folder]').forEach(button => {
            if (button.dataset.folder === folder) button.setAttribute('aria-current', 'page');
            else button.removeAttribute('aria-current');
        });
        $('mailTitle').textContent = folders[folder];
        closeReader();
        load(true, false, false, message);
    }

    function listStatus(text) {
        $('mailListStatus').textContent = text;
        $('mailListStatus').hidden = !text;
        $('mailWelcome').querySelector('p').hidden = !state.rows.length;
    }

    function updateListStatus() {
        $('mailTotal').textContent = state.total || '';
        $('mailMore').hidden = state.rows.length >= state.total;
        const empty = state.query ? '没有找到相关邮件' : {inbox: '收件箱为空', drafts: '暂无草稿', sent: '暂无已发送邮件'}[state.folder];
        listStatus(state.rows.length ? '' : empty);
    }

    // 邮件服务器每次存稿都会分配新编号。只替换对应行，保留已加载范围和滚动锚点。
    function onEdit({action, previous, message}) {
        edits++;
        const save = action === 'save';
        state.drafts = Math.max(0, state.drafts + Number(save) - Number(!!previous));
        badge('mailDrafts', state.drafts);
        if (state.folder !== 'drafts' && !(state.folder === 'sent' && action === 'send')) return;
        const pane = app.querySelector('.mail-scroll');
        const list = $('mailList');
        const top = pane.scrollTop;
        const anchor = top && Array.from(list.children).find(row =>
            row.dataset.id !== previous && row.getBoundingClientRect().bottom > pane.getBoundingClientRect().top);
        const before = anchor && anchor.getBoundingClientRect().top;
        const term = state.query.toLowerCase();
        const include = message && message.folder === state.folder && (!term ||
            [message.subject, message.preview, ...[...message.from, ...message.to, ...message.cc].flatMap(p => [p.name, p.email])]
                .some(field => field?.toLowerCase().includes(term)));
        const index = state.rows.findIndex(m => m.id === previous || m.id === message?.id);
        if (index !== -1) {
            list.children[index].remove();
            state.rows.splice(index, 1);
            state.total--;
        }
        if (include) {
            list.prepend(buildRow(message));
            state.rows.unshift(message);
            state.total++;
        }
        if (state.folder === 'drafts' && !term) state.total = state.drafts;
        updateListStatus();
        if (anchor) pane.scrollTop += anchor.getBoundingClientRect().top - before;
    }

    // 翻页、阅读或写信时只核对收件箱首封和目录计数，不移动用户的阅读位置。
    function keepList() {
        return !!state.query || state.rows.length > 30 || app.querySelector('.mail-scroll').scrollTop > 0
            || workspace.classList.contains('reading') || composer.isEditing() || !$('mailIncoming').hidden;
    }

    async function checkMail() {
        if (signal.aborted || document.hidden || checking || $('mailMore').disabled || $('mailMark').disabled) return;
        checking = true;
        try {
            await load(false, false, true);
        } finally {
            checking = false;
        }
    }

    function mergePage(page, more) {
        const unique = new Map((more ? state.rows : []).concat(page.messages).map(m => [m.id, m]));
        const added = page.total - state.total;
        if (more) {
            // 翻页期间也可能刚好收到新邮件。尚未加载的头部邮件不计入当前列表的总数。
            if (state.folder === 'inbox' && !state.query) {
                pendingCount = Math.max(0, added);
                $('mailIncoming').hidden = !pendingCount;
            }
        } else if (!$('mailIncoming').hidden) {
            // 只新增了头部邮件时，保留已加载的后续页及其选中项。
            if (added > 0 && added < page.messages.length
                    && page.messages.slice(added).every((m, i) => m.id === state.rows[i]?.id)) {
                for (const row of state.rows.slice(page.messages.length - added)) unique.set(row.id, row);
            }
            app.querySelector('.mail-scroll').scrollTop = 0;
            $('mailIncoming').hidden = true;
            pendingCount = 0;
        }
        state.rows = Array.from(unique.values());
        state.total = page.total - pendingCount;
        renderRows();
        updateListStatus();
    }

    async function load(reset = false, more = false, background = false, message = null) {
        const requestId = ++listRequest, revision = edits, reading = readRequest;
        const seen = seenRevision, headOnly = background && keepList();
        const offset = more ? state.rows.length + pendingCount : 0;
        if (reset) {
            pendingCount = 0;
            $('mailIncoming').hidden = true;
            $('mailList').inert = false;
            state.rows = [];
            state.total = 0;
            $('mailTotal').textContent = '';
            $('mailList').replaceChildren();
            $('mailMore').hidden = true;
            listStatus('正在加载…');
            app.querySelector('.mail-scroll').scrollTop = 0;
        }
        if (!background) {
            $('mailRefresh').classList.add('busy');
            $('mailMore').disabled = true;
        }
        const query = new URLSearchParams(headOnly
            ? {folder: 'inbox', limit: 1} : {folder: state.folder, offset, q: state.query});
        try {
            const page = await request('messages?' + query);
            if (listRequest !== requestId) return;
            if (background && (seen !== seenRevision || $('mailMark').disabled)) return;
            if (!background && revision !== edits && state.folder !== 'inbox') {
                // 与存稿并发的查询可能仍返回旧草稿。重读同一页，不覆盖本地已确认的修改。
                return load(reset, more, background, message);
            }
            state.unread = page.unread;
            badge('mailUnread', page.unread);
            if (revision === edits) {
                state.drafts = page.drafts;
                badge('mailDrafts', state.drafts);
            }
            // 请求发出后，用户可能才开始编辑、滚动或打开邮件。
            if (background && (headOnly || keepList() || revision !== edits || reading !== readRequest)) {
                const latest = page.messages[0]?.id;
                const incoming = state.folder === 'inbox' && !state.query && latest && !state.rows.some(m => m.id === latest);
                $('mailIncoming').hidden = !incoming;
                pendingCount = incoming ? Math.max(0, page.total - state.total) : 0;
                return;
            }
            mergePage(page, more);
            // 列表请求期间用户已返回或打开其他邮件，不再恢复先前的阅读区。
            if (reading !== readRequest) return;
            if (message) openMail({id: message}, false, true);
            else if (reset && !narrow.matches && state.folder !== 'drafts' && state.rows[0]?.seen) openMail(state.rows[0], true);
        } catch (error) {
            if (listRequest !== requestId) return;
            if (!state.rows.length) listStatus(error.message);
            else if (!background) toast(error.message);
        } finally {
            if (!background && listRequest === requestId) {
                $('mailRefresh').classList.remove('busy');
                $('mailMore').disabled = false;
            }
        }
    }

    async function openMail(row, preview = false, restoring = false) {
        if (row.folder === 'drafts' && composer.active(row.id)) return;
        const serial = ++readRequest;
        try {
            const m = await request('messages/' + encodeURIComponent(row.id));
            if (serial !== readRequest) return;
            if (m.folder !== state.folder) throw new Error('邮件已移动，请刷新列表');
            if (m.folder === 'drafts') {
                composer.edit(m);
                return;
            }
            if (!preview && !restoring) setRoute(m.id, !!history.state?.mailReader);
            state.current = m;
            if (!preview) workspace.classList.add('reading');
            $('mailReader').hidden = false;
            $('mailWelcome').hidden = true;
            $('mailReadSubject').textContent = m.subject || '（无主题）';
            const from = names(m.from) || '未知发件人';
            $('mailAvatar').textContent = from.slice(0, 1).toUpperCase();
            $('mailFrom').textContent = from;
            $('mailFromAddress').textContent = m.from[0]?.email === from ? '' : m.from[0]?.email || '';
            $('mailDate').textContent = date(m.date, true);
            const details = $('mailHeaders');
            details.open = false;
            details.querySelector('summary').textContent = '收件人　' + (names(m.to) || '未显示') +
                (m.cc.length ? '　抄送　' + names(m.cc) : '');
            const header = details.querySelector('div');
            header.replaceChildren(element('p', '', '发件人　' + fullNames(m.from)), element('p', '', '收件人　' + fullNames(m.to)));
            if (m.cc.length) header.append(element('p', '', '抄送　' + fullNames(m.cc)));
            $('mailContent').textContent = m.body;
            $('mailReader').querySelector('article').scrollTop = 0;
            $('mailReplyAll').hidden = m.to.length + m.cc.length < 2 || m.folder === 'sent';
            $('mailReply').hidden = m.folder === 'sent';
            $('mailMark').hidden = m.folder !== 'inbox';
            const links = $('mailDownloads');
            links.hidden = !m.attachments.length;
            links.replaceChildren(element('h3', '', '附件（' + m.attachments.length + '）'));
            m.attachments.forEach((file, i) => {
                const link = element('a', 'mail-attachment');
                link.href = '/api/mail/messages/' + encodeURIComponent(m.id) + '/attachments/' + i;
                link.dataset.nativeNav = '';
                link.append(icon('clip'), element('span', '', file.name), element('small', '', size(file.size)), icon('mail-download'));
                links.append(link);
            });
            markLabel();
            $('mailList').querySelector('[aria-current]')?.removeAttribute('aria-current');
            listed(m.id)?.setAttribute('aria-current', 'true');
            if (!preview && !m.seen && m.folder === 'inbox') await mark(m, true);
        } catch (error) {
            if (serial !== readRequest) return;
            if (restoring) {
                closeReader();
                setRoute(null, true);
            }
            toast(error.message);
        }
    }

    function markLabel() {
        $('mailMark').querySelector('span').textContent = state.current?.seen ? '标为未读' : '标为已读';
    }

    async function mark(m, seen) {
        $('mailMark').disabled = true;
        try {
            await request('messages/' + encodeURIComponent(m.id) + '/seen?seen=' + seen, 'POST');
            seenRevision++;
            m.seen = seen;
            const row = state.rows.find(item => item.id === m.id);
            if (row && row.seen !== seen) {
                row.seen = seen;
                state.unread = Math.max(0, state.unread + (seen ? -1 : 1));
                badge('mailUnread', state.unread);
                listed(m.id)?.classList.toggle('unread', !seen);
            }
            markLabel();
        } catch (error) { toast(error.message); }
        finally { $('mailMark').disabled = false; }
    }

    async function connect() {
        clearTimeout(refreshTimer);
        $('mailRetry').hidden = true;
        try {
            const session = await request('session');
            if (signal.aborted) return;
            state.self = session.self;
            app.dataset.mode = session.mode;
            app.dataset.address = session.self.email;
            $('mailOwner').textContent = session.self.name;
            $('mailAddress').textContent = session.self.email;
            $('mailOffline').hidden = true;
            workspace.hidden = false;
            composer = createMailComposer({$, state, request, toast, icon, element, size, fullNames, date, onEdit,
                signal, cleanup, beforeLeave});
            $('mailCompose').onclick = () => composer.edit();
            $('mailReply').onclick = () => composer.respond(state.current, 'reply');
            $('mailReplyAll').onclick = () => composer.respond(state.current, 'all');
            $('mailForward').onclick = () => composer.respond(state.current, 'forward');
            $('mailBack').onclick = () => {
                if (history.state?.mailReader) history.back();
                else {
                    closeReader();
                    setRoute(null, true);
                }
            };
            $('mailMark').onclick = () => mark(state.current, !state.current.seen);
            $('mailMore').onclick = () => load(false, true);
            $('mailRefresh').onclick = () => load();
            $('mailIncoming').onclick = () => load();
            app.querySelectorAll('[data-folder]').forEach(button => button.onclick = () => selectFolder(button.dataset.folder));
            $('mailSearch').oninput = () => {
                // 不让用户在防抖间隔内点开马上会被旧查询覆盖的邮件。
                clearTimeout(searchTimer);
                listRequest++;
                $('mailIncoming').hidden = true;
                $('mailList').inert = true;
                $('mailMore').disabled = true;
                state.query = $('mailSearch').value.trim();
                closeReader();
                setRoute(null, true);
                searchTimer = setTimeout(() => load(true), 280);
            };
            onPop(url => {
                if (url.pathname !== '/mail' || url.searchParams.has('composeTo')) return false;
                restoreRoute();
                return true;
            });
            restoreRoute(true);
            polling = setInterval(checkMail, 30000);
            document.addEventListener('visibilitychange', checkMail, {signal});
        } catch (error) {
            if (signal.aborted) return;
            $('mailOffline').querySelector('p').textContent = error.message;
            $('mailRetry').hidden = false;
            if (error.status === 503) refreshTimer = setTimeout(connect, 5000);
        }
    }

    $('mailRetry').onclick = connect;
    connect();
});
