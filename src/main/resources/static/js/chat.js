FlowPage.register('chat', ({signal, cleanup, onPop, push, replace}) => {
    const root = document.getElementById('chat');
    const $ = id => root.querySelector('#' + id);
    const watermark = root.querySelector('.chat-watermark');
    const watermarkLabel = watermark.querySelector('text');
    const APPROVALS = -1;
    const chatPath = id => '/chat/' + (id === APPROVALS ? 'approvals' : id || 'company');
    const approvals = createApprovalCards({root, $, node, api, sync, message, signal});
    let peer = Number(root.dataset.peer);
    let company = peer === 0;
    let url = '/api/chat/' + peer;
    const scroll = $('chatScroll');
    const form = $('compose');
    const input = $('chatBody');
    const recent = $('recent');
    let recentTop = 0;
    // 从通讯录进来的新同事可能尚未收发过消息，不在最近会话接口中。
    const initialPeer = {id: peer, name: root.dataset.name, enabled: !form.hidden, subtitle: $('peerInfo').textContent};
    const drafts = new Map();
    let room = new AbortController();
    const finder = $('chatFinder'), context = $('chatContext');
    let first = 0, last = null, incoming = 0, seenThrough = 0, readThrough = 0;
    let lastTime, chats = [], busy = false, queued = false, reading = false, catchingUp = false;
    let timer, readTimer, stream, readers = [], failures = 0;
    let navigation = null, windowVersion = 0, skippedUnread = false;
    const outbox = new Map();
    const mobile = window.matchMedia('(max-width: 800px)');
    const inRoom = () => root.classList.contains('has-peer') || !mobile.matches;
    const clock = new Intl.DateTimeFormat('zh-CN', {timeZone: 'Asia/Shanghai', hour: '2-digit', minute: '2-digit'});
    const date = new Intl.DateTimeFormat('sv-SE', {timeZone: 'Asia/Shanghai'});

    function timestamp(time, full) {
        const day = time.slice(0, 10);
        const today = date.format(new Date());
        const hour = clock.format(new Date(time + '+08:00'));
        if (day === today) return hour;
        const label = day.slice(today.slice(0, 4) === day.slice(0, 4) ? 5 : 0).replaceAll('-', '/');
        return full ? label + ' ' + hour : label;
    }

    function node(tag, text, cls) {
        const element = document.createElement(tag);
        if (cls) element.className = cls;
        if (text) element.textContent = text;
        return element;
    }

    async function api(path, params, lifetime = room.signal) {
        const options = { cache: 'no-store', headers: { Accept: 'application/json' } };
        if (params) {
            options.method = 'POST';
            options.body = new URLSearchParams({ ...params, _csrf: root.dataset.token });
        }
        const controller = new AbortController();
        const abort = () => controller.abort();
        const timeout = setTimeout(abort, 12000);
        lifetime.addEventListener('abort', abort, {once: true});
        try {
            const result = await fetch(path, {...options, signal: controller.signal});
            lifetime.throwIfAborted();
            if (result.redirected || result.status === 401 || result.status === 403) {
                // 登录已失效或其他标签页切换了账号。停止旧会话订阅并重新走页面鉴权。
                disconnect();
                window.location.replace('/chat');
                throw new Error('登录状态已变化，请刷新页面');
            }
            if (result.status === 204) return;
            const data = await result.json();
            lifetime.throwIfAborted();
            if (!result.ok) throw new Error(data.error || data.message || '请求未完成，请重试');
            if (data.actor != null && String(data.actor) !== root.dataset.actor) {
                disconnect();
                window.location.replace('/chat');
                throw new Error('登录账号已切换');
            }
            return data;
        } finally {
            lifetime.removeEventListener('abort', abort);
            clearTimeout(timeout);
        }
    }

    function message(error, fallback) {
        return /[一-龥]/.test(error.message) ? error.message : fallback;
    }

    function list() {
        const term = $('filterChat').value.trim().toLowerCase();
        if (recent.clientHeight) recentTop = recent.scrollTop;
        const focused = recent.contains(document.activeElement) && document.activeElement.href;
        const nodes = [];
        for (const chat of chats) {
            const p = chat.peer;
            if (![p.name, p.position, p.department].join(' ').toLowerCase().includes(term)) continue;
            const link = node('a', '', 'chat-person');
            link.href = chatPath(p.id);
            if (p.id === peer && inRoom()) link.setAttribute('aria-current', 'page');
            const summary = node('span', '', 'chat-person-main');
            const heading = node('span');
            heading.append(node('strong', p.name), node('time', chat.time && timestamp(chat.time)));
            const preview = node('span');
            preview.append(node('small', chat.preview || (p.id === 0 ? p.memberCount + ' 人' : '暂无消息')));
            if (chat.unread) preview.append(node('b', chat.unread > 99 ? '99+' : String(chat.unread)));
            summary.append(heading, preview);
            const avatar = p.id === APPROVALS ? $('approvalAvatar').content.cloneNode(true) : p.id === 0 ? $('companyAvatar').content.cloneNode(true)
                : node('span', p.name.charAt(0), 'avatar peer-' + (p.id % 3));
            link.append(avatar, summary);
            nodes.push(link);
        }
        recent.replaceChildren(...nodes);
        if (focused) nodes.find(link => link.href === focused)?.focus({preventScroll: true});
        recent.scrollTop = recentTop;
        $('noChats').hidden = !!nodes.length;
        $('noChats').textContent = '没有匹配的会话';
        if (current()) updatePeer(current().peer);
        const total = chats.reduce((sum, c) => sum + c.unread, 0);
        document.querySelectorAll('[data-chat-badge]').forEach(badge => {
            badge.classList.toggle('is-hidden', !total);
            badge.textContent = total > 99 ? '99+' : String(total);
        });
    }
    $('filterChat').oninput = list;

    function updatePeer(person) {
        root.dataset.name = person.name;
        root.querySelector('.chat-room h2').textContent = person.name;
        $('peerInfo').textContent = person.subtitle ?? (person.id === 0 ? person.memberCount + ' 人'
            : [person.department, person.position].filter(Boolean).join(' · '));
        form.hidden = !person.enabled;
        $('peerDisabled').hidden = person.enabled || person.id === APPROVALS;
        input.placeholder = '发消息给' + person.name;
    }

    const atBottom = () => scroll.scrollHeight - scroll.scrollTop - scroll.clientHeight < 50;
    const liveVisible = () => inRoom() && !document.hidden && context.hidden && finder.hidden;
    const current = () => chats.find(c => c.peer.id === peer);

    function scheduleRead() {
        clearTimeout(readTimer);
        if (!signal.aborted && incoming > seenThrough && liveVisible()) readTimer = setTimeout(acknowledge, 200);
    }

    // 只确认已滚动到末尾的来信。服务端用该条消息的发送时间和编号确定已读边界。
    function visibleThrough() {
        const bounds = scroll.getBoundingClientRect();
        const bottom = Math.min(bounds.bottom, window.innerHeight);
        const top = Math.max(bounds.top, 0);
        for (let row = $('messages').lastElementChild; row; row = row.previousElementSibling) {
            if (!row.dataset.messageId || row.classList.contains('mine')) continue;
            const id = Number(row.dataset.messageId);
            if (id <= seenThrough) break;
            const edge = row.getBoundingClientRect().bottom;
            if (edge <= top) break;
            if (edge <= bottom + 1) {
                const rect = row.querySelector('.bubble').getBoundingClientRect();
                const hit = document.elementFromPoint((rect.left + rect.right) / 2, rect.bottom - 5);
                return row.contains(hit) ? id : 0;
            }
        }
        return 0;
    }

    async function acknowledge() {
        const unread = current()?.firstUnread;
        if (!liveVisible() || reading || skippedUnread || !unread || incoming <= seenThrough) return;
        const through = visibleThrough();
        if (through < unread) return;
        const session = room.signal;
        reading = true;
        try {
            await api(url + '/read', { through });
            if (session.aborted) return;
            seenThrough = Math.max(seenThrough, through);
            sync();
        } catch {
            // 网络恢复后使用相同的实际接收边界再次确认。
        } finally { if (!session.aborted) reading = false; }
    }

    function receipt(el) {
        const id = Number(el.dataset.sent);
        const count = company ? readers.reduce((sum, r) => r.firstId <= id && r.through >= id ? sum + r.count : sum, 0) : 0;
        const unread = company ? !count : id > readThrough;
        el.classList.toggle('unread', unread);
        el.textContent = unread ? '未读' : company ? count + ' 人已读' : '已读';
    }

    function lineNode(line, selected = false) {
        const row = node('div', '', line.mine ? 'chat-line mine' : 'chat-line');
        row.dataset.messageId = line.id;
        row.title = timestamp(line.time, true);
        if (selected) row.classList.add('is-located');
        if (line.result) {
            approvals.render(row, line.result);
            return row;
        }
        const name = line.senderName;
        const avatar = node('span', line.mine ? root.dataset.self : name.charAt(0),
            line.mine ? 'avatar' : 'avatar peer-' + (line.senderId % 3));
        const bubble = node('p', line.body, 'bubble');
        row.append(avatar);
        if (company && !line.mine) {
            const content = node('div', '', 'group-content');
            content.append(node('span', name, 'sender-name'), bubble);
            row.append(content);
        } else row.append(bubble);
        if (line.mine) {
            const state = node('small');
            state.dataset.sent = line.id;
            receipt(state);
            row.append(state);
        }
        if (!company) row.append(taskLink(line.id));
        return row;
    }

    function taskLink(id) {
        const task = node('a', '', 'line-task');
        task.href = '/tasks/new?messageId=' + id;
        task.title = '新建任务';
        task.setAttribute('aria-label', '从此消息新建任务');
        const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
        svg.setAttribute('class', 'icon-sm');
        svg.setAttribute('aria-hidden', 'true');
        const use = document.createElementNS(svg.namespaceURI, 'use');
        use.setAttribute('href', '/icons.svg#check-square');
        svg.append(use);
        task.append(svg);
        return task;
    }

    function fragment(lines, previous, selected, unread) {
        const result = document.createDocumentFragment();
        for (const line of lines) {
            if (!previous || line.time.slice(0, 10) !== previous.slice(0, 10)
                || Date.parse(line.time) - Date.parse(previous) > 300000) {
                result.append(node('time', timestamp(line.time, true), 'line-time'));
            }
            previous = line.time;
            if (line.id === unread) result.append(node('div', '以下为新消息', 'unread-divider'));
            result.append(lineNode(line, line.id === selected));
        }
        return result;
    }

    // 跳到最新只替换可视窗口，未读区间有缺口时不越过它提交回执。
    function updateJump() {
        const button = $('jump');
        button.hidden = !skippedUnread && !catchingUp && atBottom();
        button.textContent = skippedUnread ? '首条未读 ↑' : '回到最新 ↓';
    }

    function navigate(target) {
        navigation = target;
        sync();
    }

    function render(batch, target) {
        if (target === 'latest' || target === 'unread') {
            windowVersion++;
            first = incoming = 0;
            last = lastTime = null;
            $('messages').replaceChildren();
            skippedUnread = target === 'latest' && current()?.firstUnread != null
                && current().firstUnread < batch.lines[0]?.id;
        }
        if (skippedUnread && !current()?.firstUnread) skippedUnread = false;
        $('newer').hidden = !catchingUp;
        const initial = last === null;
        if (initial) $('older').hidden = !batch.more;
        const lines = batch.lines.filter(line => line.id > (last || 0));
        if (lines.length) {
            const follow = initial || (target !== 'next' && atBottom());
            const unread = target !== 'latest' && (initial || !follow || catchingUp) ? current()?.firstUnread : null;
            const part = fragment(lines, lastTime, null, unread);
            const divider = part.querySelector('.unread-divider');
            for (const line of lines) {
                if (line.mine) removePending(line.clientId);
                else incoming = Math.max(incoming, line.id);
            }
            if (!first) first = lines[0].id;
            lastTime = lines.at(-1).time;
            last = lines.at(-1).id;
            $('messages').append(part);
            $('noLines').hidden = true;
            if (follow && divider) {
                scroll.scrollTop += divider.getBoundingClientRect().top - scroll.getBoundingClientRect().top - 18;
            } else if (follow) scroll.scrollTop = scroll.scrollHeight;
            if (target === 'next') {
                // 点击继续阅读后留在两页交界处，不滚过刚加载的内容。
                const next = $('messages').querySelector('[data-message-id="' + lines[0].id + '"]');
                scroll.scrollTop += next.getBoundingClientRect().top - scroll.getBoundingClientRect().top - 20;
            }
        }
        if (initial && last === null) last = 0;
        $('noLines').hidden = !!first;
        updateJump();
    }

    function connectionError(error) {
        const status = $('chatStatus');
        status.hidden = false;
        status.textContent = error.message.includes('登录') ? error.message : '连接中断，正在重试…';
        const retry = node('button', '重新连接', 'panel-link');
        retry.type = 'button';
        retry.onclick = sync;
        status.append(retry);
    }

    // 每个前台消息页只维持一个事件流，切换会话无需重连。所有数据仍由原接口按游标补拉。
    function disconnect() {
        clearTimeout(timer);
        stream?.close();
        stream = null;
    }

    function connect() {
        if (document.hidden || signal.aborted) return disconnect();
        if (stream?.readyState === 2) disconnect();
        if (stream || !window.EventSource) return sync();
        const source = stream = new EventSource('/api/chat/updates');
        // 先订阅后读取，重连也补拉。代理若阻塞事件流握手，仍尽快展示消息。
        timer = setTimeout(sync, 350);
        source.onopen = () => { if (source === stream) sync(); };
        source.onmessage = event => {
            if (source !== stream) return;
            if (event.data === 'receipt' && (!company || !inRoom() || !root.querySelector('[data-sent]'))) return;
            sync();
        };
        source.onerror = () => {
            if (source !== stream || failures || busy) return;
            clearTimeout(timer);
            timer = setTimeout(sync, 200);
        };
    }

    async function sync() {
        clearTimeout(timer);
        const session = room.signal;
        if (document.hidden || session.aborted) return;
        if (busy) { queued = true; return; }
        busy = true;
        const target = navigation;
        navigation = null;
        if (target) $('jump').disabled = $('newer').disabled = true;
        try {
            // 离最新消息还有多页时，轮询只更新会话摘要；由读者决定何时加载下一页。
            let query = '';
            if (inRoom() && (!catchingUp || target)) {
                query = '?peer=' + peer;
                if (target !== 'latest') {
                    query += '&resume=true';
                    if (target !== 'unread' && last !== null) query += '&after=' + last;
                }
            }
            const data = await api('/api/chat' + query);
            if (session.aborted) return;
            root.querySelector('.chat-room').removeAttribute('aria-busy');
            const label = data.watermark || '';
            if (watermarkLabel.textContent !== label) watermarkLabel.textContent = label;
            watermark.hidden = !label;
            failures = 0;
            $('chatStatus').hidden = true;
            const prior = chats.find(c => c.peer.id === APPROVALS);
            const updated = data.chats.find(c => c.peer.id === APPROVALS);
            if (chats.length && (prior?.unread !== updated?.unread ||
                    prior?.revision?.closed !== updated?.revision?.closed)) {
                document.dispatchEvent(new Event('approvalchatupdated'));
            }
            if (peer === APPROVALS) {
                const before = prior?.revision, after = updated?.revision;
                const changed = await approvals.reconcile(before, after, lineNode, data.batch?.lines);
                if (session.aborted) return;
                if (changed) {
                    const head = $('messages').querySelector('[data-message-id]');
                    first = head ? Number(head.dataset.messageId) : 0;
                    if (!head) lastTime = null;
                    refreshMatches();
                    if (!$('contextLines').querySelector('[data-message-id]') && !context.hidden) {
                        $('contextStatus').textContent = '原消息已被清理或替换';
                        $('contextOlder').hidden = $('contextNewer').hidden = true;
                    }
                }
                // 不同申请可能逆序提交。若未读插到了已加载的游标之前，重新从未读边界补齐。
                if (after && data.batch && last !== null && !target && !data.moreNew
                        && after.total > (before?.total || 0) + data.batch.lines.length) {
                    navigation = 'unread';
                    queued = true;
                    return;
                }
                if (before && !after) {
                    $('messages').replaceChildren();
                    first = incoming = seenThrough = 0;
                    last = lastTime = null;
                }
            }
            if (initialPeer.id > 0 && !data.chats.some(c => c.peer.id === initialPeer.id)) {
                data.chats.splice(1, 0, {peer: initialPeer, preview: '暂无消息', unread: 0});
            }
            if (JSON.stringify(chats) !== JSON.stringify(data.chats) || !$('recent').children.length) {
                chats = data.chats;
                list();
            }
            if (data.batch && inRoom()) {
                if (company && JSON.stringify(readers) !== JSON.stringify(data.readers)) {
                    readers = data.readers;
                    root.querySelectorAll('[data-sent]').forEach(receipt);
                } else if (data.readThrough > readThrough) {
                    readThrough = data.readThrough;
                    root.querySelectorAll('[data-sent].unread').forEach(receipt);
                }
                seenThrough = peer === APPROVALS ? data.seenThrough : Math.max(seenThrough, data.seenThrough);
                catchingUp = data.moreNew;
                render(data.batch, target);
                if (!context.hidden) $('backLive').textContent = current()?.unread
                    ? '回到最新 · ' + current().unread + ' 条未读' : '回到最新';
            }
        } catch (error) {
            if (session.aborted) return;
            failures++;
            connectionError(error);
        } finally {
            if (session.aborted) return;
            if (target) $('jump').disabled = $('newer').disabled = false;
            scheduleRead();
            busy = false;
            // 低频校对弥补实例切换、代理丢包与人员信息更新，断流或旧浏览器恢复短轮询。
            const wait = failures ? Math.min(30000, 1000 * 2 ** Math.min(5, failures - 1))
                : stream?.readyState === 1 ? 15000 : 2500;
            timer = setTimeout(sync, queued ? 0 : wait);
            queued = false;
        }
    }

    // 支持在历史定位窗口独立向前和向后翻页，不改变实时会话的续传位置。
    async function loadPage(button, pane, target, boundary, previous, version) {
        button.disabled = true;
        const session = room.signal;
        const windowAtRequest = windowVersion;
        try {
            const path = previous ? '/history?before=' : '/newer?after=';
            const batch = await api(url + path + boundary);
            if (version == null ? windowAtRequest !== windowVersion : version !== contextVersion) return;
            const height = pane.scrollHeight;
            const part = fragment(batch.lines);
            if (previous) target.prepend(part);
            else target.append(part);
            button.hidden = !batch.more;
            button.textContent = previous ? '查看更早消息' : '查看后续消息';
            if (previous) pane.scrollTop += pane.scrollHeight - height;
            if (target === $('messages') && batch.lines.length) first = batch.lines[0].id;
        } catch {
            if (!session.aborted && (version == null || version === contextVersion)) button.textContent = '加载失败，点击重试';
        } finally { if (!session.aborted) button.disabled = false; }
    }

    let contextVersion = 0;
    function finderVisible(visible) {
        if (visible && recent.clientHeight) recentTop = recent.scrollTop;
        finder.hidden = !visible;
        root.classList.toggle('is-finding', visible);
        $('openFinder').setAttribute('aria-expanded', String(visible));
        if (visible) $('findTerm').focus();
        else {
            recent.scrollTop = recentTop;
            $('openFinder').focus();
            scheduleRead();
        }
    }

    async function locate(id) {
        const version = ++contextVersion;
        context.hidden = false;
        if (mobile.matches) finderVisible(false);
        $('contextStatus').textContent = '正在定位…';
        $('contextLines').replaceChildren();
        $('contextOlder').hidden = $('contextNewer').hidden = true;
        try {
            const data = await api(url + '/context?messageId=' + id);
            if (version !== contextVersion) return;
            $('contextLines').append(fragment(data.lines, null, id));
            $('contextOlder').hidden = !data.older;
            $('contextNewer').hidden = !data.newer;
            $('contextStatus').textContent = '历史消息';
            const pane = $('contextScroll');
            const hit = pane.querySelector('.is-located');
            pane.scrollTop += hit.getBoundingClientRect().top - pane.getBoundingClientRect().top
                - Math.max(10, (pane.clientHeight - hit.offsetHeight) / 2);
            pane.focus({preventScroll: true});
            const address = new URL(location.href);
            address.searchParams.set('messageId', id);
            replace(address);
        } catch (error) {
            if (version !== contextVersion) return;
            $('contextStatus').textContent = message(error, '定位失败，请重试');
            const retry = node('button', '重新定位', 'chat-more');
            retry.onclick = () => locate(id);
            $('contextLines').append(retry);
        }
    }

    function returnLive() {
        contextVersion++;
        context.hidden = true;
        $('contextLines').replaceChildren();
        const address = new URL(location.href);
        address.searchParams.delete('messageId');
        replace(address);
        scroll.focus({preventScroll: true});
        navigate('latest');
    }

    let request = 0;
    function setupFinder() {
        let term = '', before;
        const status = $('findStatus'), more = $('findMore'), results = $('matches');
        const find = async append => {
            const version = ++request;
            if (!append) {
                term = $('findTerm').value.trim();
                before = null;
                results.replaceChildren();
                more.hidden = true;
            }
            status.hidden = !term;
            if (!term) {
                $('findTerm').focus();
                return;
            }
            status.textContent = '正在查找…';
            more.disabled = true;
            try {
                const batch = await api(url + '/search', before ? {q: term, before} : {q: term});
                if (version !== request) return;
                for (const line of batch.lines) {
                    const button = node('button', '', 'chat-match');
                    const label = node('span');
                    label.append(node('strong', line.mine ? '我' : line.senderName),
                        node('time', timestamp(line.time, true)));
                    const text = node('span');
                    const body = line.result ? [line.body, line.result.title, line.result.reason]
                        .find(value => value?.toLowerCase().includes(term.toLowerCase())) || line.body : line.body;
                    const index = body.toLowerCase().indexOf(term.toLowerCase());
                    if (index >= 0) {
                        const start = Math.max(0, index - 24);
                        text.append((start ? '…' : '') + body.slice(start, index),
                            node('mark', body.slice(index, index + term.length)), body.slice(index + term.length));
                    } else text.textContent = body;
                    button.append(label, text);
                    button.onclick = () => {
                        results.querySelector('.active')?.classList.remove('active');
                        button.classList.add('active');
                        locate(line.id);
                    };
                    results.append(button);
                    before = line.id;
                }
                status.hidden = !!results.children.length;
                status.textContent = '没有匹配的聊天记录';
                more.hidden = !batch.more;
            } catch (error) {
                if (version === request) status.textContent = message(error, '查找失败，请重试');
            } finally { if (version === request) more.disabled = false; }
        };
        $('openFinder').onclick = () => finderVisible(finder.hidden);
        $('closeFinder').onclick = () => finderVisible(false);
        $('findForm').onsubmit = event => { event.preventDefault(); find(false); };
        more.onclick = () => find(true);
        $('backLive').onclick = returnLive;
        for (const previous of [true, false]) {
            const button = $(previous ? 'contextOlder' : 'contextNewer');
            button.onclick = () => {
                const lines = $('contextLines').querySelectorAll('[data-message-id]');
                const edge = lines[previous ? 0 : lines.length - 1];
                loadPage(button, $('contextScroll'), $('contextLines'), edge.dataset.messageId, previous, contextVersion);
            };
        }
        document.addEventListener('keydown', event => {
            if (event.key !== 'Escape' || $('chatDecision').open) return;
            if (!finder.hidden) finderVisible(false);
            else if (!context.hidden) returnLive();
        }, {signal});
        return () => {
            if (!term) return;
            if (!finder.hidden && $('findTerm').value.trim() === term) find(false);
            else {
                request++;
                term = '';
                results.replaceChildren();
                more.hidden = status.hidden = true;
            }
        };
    }

    function openContext(address) {
        const target = address.searchParams.get('messageId');
        if (target && /^[1-9]\d*$/.test(target)) locate(Number(target));
    }

    const refreshMatches = setupFinder();
    openContext(new URL(location.href));
    $('older').onclick = () => loadPage($('older'), scroll, $('messages'), first, true);
    $('newer').onclick = () => navigate('next');
    $('jump').onclick = () => {
        if (skippedUnread) return navigate('unread');
        if (catchingUp) return navigate('latest');
        scroll.scrollTop = scroll.scrollHeight;
        scheduleRead();
    };
    scroll.onscroll = () => {
        updateJump();
        scheduleRead();
    };
    mobile.addEventListener('change', () => {
        if (!inRoom()) finderVisible(false);
        list();
        sync();
    }, {signal});

    // 待发送内容只保存在当前页。响应丢失后，重试和轮询回显均按同一个 clientId 确认。
    function removePending(clientId) {
        const entry = outbox.get(clientId);
        if (!entry) return;
        entry.element.remove();
        outbox.delete(clientId);
        $('outbox').hidden = !$('outbox').childElementCount;
    }

    async function send(entry) {
        const {clientId, body, element} = entry;
        const state = node('span', '发送中…');
        element.replaceChildren(node('span', body, 'pending-body'), state);
        try {
            // 已发出的消息属于原会话，切换同事后仍等待其结果。
            await api('/api/chat/' + entry.peer + '/send', {body, clientId}, signal);
            if (signal.aborted) return;
            removePending(clientId);
            if (entry.peer === peer && catchingUp) navigate('latest');
            else sync();
        } catch (error) {
            if (signal.aborted || !outbox.has(clientId)) return;
            state.textContent = message(error, '发送失败');
            state.className = 'pending-error';
            const retry = node('button', '重试', 'panel-link');
            retry.type = 'button';
            retry.onclick = () => send(entry);
            const edit = node('button', '重新编辑', 'panel-link');
            edit.type = 'button';
            edit.onclick = () => {
                const input = $('chatBody');
                if (input.value) {
                    $('sendError').textContent = '请先处理输入框中的内容';
                    return;
                }
                input.value = body;
                input.dispatchEvent(new Event('input'));
                input.focus();
                removePending(clientId);
            };
            element.append(retry, edit);
            sync();
        }
    }

    function setupComposer() {
        const button = form.querySelector('button');
        function update() {
            $('sendError').textContent = '';
            button.disabled = !input.value.trim();
        }
        input.oninput = update;
        input.onkeydown = event => {
            if (event.key === 'Enter' && !event.shiftKey && !event.isComposing && event.keyCode !== 229) {
                event.preventDefault();
                if (!button.disabled) form.requestSubmit();
            }
        };
        form.onsubmit = event => {
            event.preventDefault();
            const body = input.value.trim();
            if (!body || form.hidden) return;
            const clientId = Array.from(crypto.getRandomValues(new Uint32Array(4)), n => n.toString(16).padStart(8, '0')).join('');
            const entry = {peer, body, clientId, element: node('div', '', 'pending-message')};
            outbox.set(clientId, entry);
            $('outbox').hidden = false;
            $('outbox').append(entry.element);
            input.value = '';
            update();
            input.focus();
            send(entry);
        };
        update();
    }
    setupComposer();

    function stopRoom() {
        approvals.close();
        room.abort();
        clearTimeout(timer);
        clearTimeout(readTimer);
        windowVersion++;
        contextVersion++;
        request++;
    }

    // 会话切换不重建左侧列表。消息窗口、回执边界、查找请求严格按会话隔离。
    function switchRoom(person, address) {
        const previous = peer;
        if (input.value) drafts.set(peer, input.value);
        else drafts.delete(peer);
        stopRoom();
        room = new AbortController();
        peer = person.id;
        company = peer === 0;
        url = '/api/chat/' + peer;
        root.dataset.peer = peer;
        if (recent.clientHeight) recentTop = recent.scrollTop;
        root.classList.toggle('has-peer', address.pathname !== '/chat');
        const panel = root.querySelector('.chat-room');
        panel.setAttribute('aria-busy', 'true');
        updatePeer(person);
        first = incoming = seenThrough = readThrough = failures = 0;
        last = lastTime = navigation = null;
        busy = queued = reading = catchingUp = skippedUnread = false;
        readers = [];
        root.classList.remove('is-finding');
        finder.hidden = context.hidden = true;
        $('openFinder').setAttribute('aria-expanded', 'false');
        $('findTerm').value = '';
        $('findStatus').hidden = true;
        $('matches').replaceChildren();
        $('contextLines').replaceChildren();
        $('messages').replaceChildren();
        $('backLive').textContent = '回到最新';
        $('older').textContent = '查看更早消息';
        for (const id of ['findMore', 'older', 'newer', 'jump', 'contextOlder', 'contextNewer']) {
            $(id).hidden = true;
            $(id).disabled = false;
        }
        $('noLines').hidden = $('chatStatus').hidden = true;
        form.action = url + '/send';
        input.value = drafts.get(peer) || '';
        input.dispatchEvent(new Event('input'));
        const pending = [...outbox.values()].filter(entry => entry.peer === peer);
        $('outbox').replaceChildren(...pending.map(entry => entry.element));
        $('outbox').hidden = !pending.length;

        recent.querySelector('[aria-current]')?.removeAttribute('aria-current');
        recent.scrollTop = recentTop;
        const linkFor = id => recent.querySelector('[href="' + chatPath(id) + '"]');
        if (inRoom()) {
            linkFor(peer)?.setAttribute('aria-current', 'page');
            if (mobile.matches) scroll.focus({preventScroll: true});
        } else {
            (linkFor(previous) || $('filterChat')).focus({preventScroll: true});
        }
        openContext(address);
        sync();
    }

    function route(address, fromHistory) {
        const match = /^\/chat(?:\/(company|approvals|\d+))?$/.exec(address.pathname);
        if (!match) return false;
        const id = match[1] === 'approvals' ? APPROVALS : Number(match[1]) || 0;
        const person = chats.find(chat => chat.peer.id === id)?.peer
            ?? (initialPeer.id === id ? initialPeer : null)
            ?? (id === 0 ? {id, enabled: true, name: '全员群', subtitle: ''} : null);
        if (!person) return false;
        if (!fromHistory) {
            if (address.href === location.href) return true;
            if (!match[1] && history.state?.chatFromList) {
                history.back();
                return true;
            }
            push(address, {chatFromList: mobile.matches && location.pathname === '/chat'});
        }
        // 桌面端 /chat 默认展示全员群，点击已打开的群不应清空正在阅读的消息。
        if (!mobile.matches && id === peer && context.hidden && !address.searchParams.has('messageId')) {
            root.classList.toggle('has-peer', address.pathname !== '/chat');
            return true;
        }
        switchRoom(person, address);
        return true;
    }
    root.addEventListener('click', event => {
        if (event.defaultPrevented || event.button !== 0 || event.ctrlKey || event.metaKey || event.altKey || event.shiftKey) return;
        const link = event.target.closest('a.chat-person, a.return-chats');
        if (link && route(new URL(link.href), false)) event.preventDefault();
    }, {signal});
    onPop(address => route(address, true));
    cleanup(stopRoom);
    cleanup(disconnect);
    document.addEventListener('visibilitychange', connect, {signal});
    window.addEventListener('pagehide', disconnect, {signal});
    window.addEventListener('online', connect, {signal});
    window.addEventListener('focus', sync, {signal});
    window.addEventListener('pageshow', event => { if (event.persisted) connect(); }, {signal});
    connect();
});
