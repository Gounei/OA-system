(() => {
    const $ = id => document.getElementById(id);
    const root = $('chat');
    const peer = Number(root.dataset.peer || 0);
    const url = '/api/chat/' + peer;
    const scroll = $('chatScroll');
    const form = $('compose');
    let first = 0, last = 0, incoming = 0, read = 0, readThrough = 0;
    let lastTime, chats = [], busy = false, queued = false, reading = false;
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

    async function api(path, params) {
        const options = { cache: 'no-store', headers: { Accept: 'application/json' } };
        if (params) {
            options.method = 'POST';
            options.body = new URLSearchParams({ ...params, _csrf: root.dataset.token });
        }
        const result = await fetch(path, options);
        if (result.redirected || result.status === 403) throw new Error('登录状态已变化，请刷新页面');
        if (result.status === 204) return;
        const data = await result.json();
        if (!result.ok) throw new Error(data.error || '请求未完成，请重试');
        return data;
    }

    function list() {
        const term = $('filterChat').value.trim().toLowerCase();
        const nodes = [];
        for (const chat of chats) {
            const p = chat.peer;
            if (![p.name, p.position, p.department].join(' ').toLowerCase().includes(term)) continue;
            const link = node('a', '', 'chat-person');
            link.href = '/chat/' + p.id;
            if (p.id === peer) link.setAttribute('aria-current', 'page');
            const summary = node('span', '', 'chat-person-main');
            const heading = node('span');
            heading.append(node('strong', p.name), node('time', chat.time && timestamp(chat.time)));
            const preview = node('span');
            preview.append(node('small', chat.preview));
            if (chat.unread) preview.append(node('b', chat.unread > 99 ? '99+' : String(chat.unread)));
            summary.append(heading, preview);
            link.append(node('span', p.name.charAt(0), 'avatar peer-' + (p.id % 3)), summary);
            nodes.push(link);
        }
        $('recent').replaceChildren(...nodes);
        $('noChats').hidden = !!nodes.length;
        $('noChats').textContent = term ? '没有匹配的会话' : '暂无会话，可从通讯录选择同事';
        if (!peer) $('welcomeTitle').textContent = chats.length ? '选择会话' : '开始一段对话';
        const total = chats.reduce((sum, c) => sum + c.unread, 0);
        const badge = document.querySelector('[data-chat-badge]');
        badge.classList.toggle('is-hidden', !total);
        badge.textContent = total > 99 ? '99+' : String(total);
    }
    $('filterChat').oninput = list;

    const atBottom = () => scroll.scrollHeight - scroll.scrollTop - scroll.clientHeight < 50;
    async function acknowledge() {
        if (!peer || document.hidden || reading || incoming <= read || !atBottom()) return;
        const through = incoming;
        reading = true;
        try {
            await api(url + '/read', { through });
            read = through;
            const chat = chats.find(c => c.peer.id === peer);
            if (chat && chat.unread && through === incoming) {
                chat.unread = 0;
                list();
            }
        } catch {
            // 下次同步时，仍只确认本窗口实际收到的消息。
        } finally { reading = false; }
    }

    function receipt(el) {
        const unread = Number(el.dataset.sent) > readThrough;
        el.classList.toggle('unread', unread);
        el.textContent = unread ? '未读' : '已读';
    }

    function render(batch, history = false) {
        const initial = !first;
        if (initial || history) $('older').hidden = !batch.more;
        if (batch.lines.length) {
            const height = scroll.scrollHeight;
            const follow = initial || atBottom() || batch.lines.at(-1).mine;
            const fragment = document.createDocumentFragment();
            let previous = history ? null : lastTime;
            for (const line of batch.lines) {
                if (!previous || line.time.slice(0, 10) !== previous.slice(0, 10)
                    || Date.parse(line.time) - Date.parse(previous) > 300000) {
                    fragment.append(node('time', timestamp(line.time, true), 'line-time'));
                }
                previous = line.time;
                const row = node('div', '', line.mine ? 'chat-line mine' : 'chat-line');
                row.title = timestamp(line.time, true);
                row.append(node('span', line.mine ? root.dataset.self : root.dataset.name.charAt(0), line.mine ? 'avatar' : 'avatar peer-' + (peer % 3)),
                    node('p', line.body, 'bubble'));
                if (line.mine) {
                    const state = node('small');
                    state.dataset.sent = line.id;
                    receipt(state);
                    row.append(state);
                } else incoming = Math.max(incoming, line.id);
                fragment.append(row);
            }
            if (initial || history) first = batch.lines[0].id;
            if (history) {
                $('messages').prepend(fragment);
                scroll.scrollTop += scroll.scrollHeight - height;
            } else {
                lastTime = previous;
                last = batch.lines.at(-1).id;
                $('messages').append(fragment);
                $('noLines').hidden = true;
                if (follow) scroll.scrollTop = scroll.scrollHeight;
                else $('jump').hidden = false;
            }
        }
        $('noLines').hidden = !!first;
    }

    async function sync() {
        if (busy) { queued = true; return; }
        if (document.hidden) return;
        busy = true;
        try {
            const data = await api('/api/chat' + (peer ? '?peer=' + peer + '&after=' + last : ''));
            $('chatStatus').hidden = true;
            if (String(data.actor) !== root.dataset.actor) {
                window.location.replace('/chat');
                return;
            }
            if (peer && !data.chats.some(c => c.peer.id === peer)) {
                data.chats.unshift({peer: {id: peer, name: root.dataset.name}, preview: '暂无消息', unread: 0});
            }
            if (JSON.stringify(chats) !== JSON.stringify(data.chats) || !$('recent').children.length) {
                chats = data.chats;
                list();
            }
            if (peer) {
                if (data.readThrough > readThrough) {
                    readThrough = data.readThrough;
                    root.querySelectorAll('[data-sent].unread').forEach(receipt);
                }
                const more = last > 0 && data.batch.more;
                render(data.batch);
                if (more) queued = true;
                else await acknowledge();
            }
        } catch (e) {
            $('chatStatus').hidden = false;
            $('chatStatus').textContent = e.message.includes('登录') ? e.message : '连接中断，正在重试…';
        } finally {
            busy = false;
            if (queued) { queued = false; sync(); }
        }
    }

    if (peer) {
        $('older').onclick = async () => {
            $('older').disabled = true;
            try {
                const batch = await api(url + '/history?before=' + first);
                render(batch, true);
                $('older').textContent = '查看更早消息';
            } catch { $('older').textContent = '加载失败，点击重试'; }
            finally { $('older').disabled = false; }
        };
        $('jump').onclick = () => { scroll.scrollTop = scroll.scrollHeight; };
        scroll.onscroll = () => {
            if (atBottom()) {
                $('jump').hidden = true;
                acknowledge();
            }
        };
    }

    if (form) {
        const input = $('chatBody');
        const button = form.querySelector('button');
        let sending = false, retry;
        function update() { button.disabled = sending || !input.value.trim(); }
        input.oninput = update;
        input.onkeydown = event => {
            if (event.key === 'Enter' && !event.shiftKey && !event.isComposing && event.keyCode !== 229) {
                event.preventDefault();
                if (!button.disabled) form.requestSubmit();
            }
        };
        form.onsubmit = async event => {
            event.preventDefault();
            const body = input.value.trim();
            if (!body || sending) return;
            sending = true;
            update();
            $('sendError').textContent = '';
            if (retry?.body !== body) {
                const clientId = Array.from(crypto.getRandomValues(new Uint32Array(4)), n => n.toString(16).padStart(8, '0')).join('');
                retry = {body, clientId};
            }
            try {
                await api(url + '/send', retry);
                if (input.value.trim() === body) input.value = '';
                retry = null;
                sync();
            } catch (error) {
                $('sendError').textContent = /[\u4e00-\u9fff]/.test(error.message) ? error.message : '发送失败，请重试';
            } finally {
                sending = false;
                update();
                input.focus();
            }
        };
        update();
    }
    document.addEventListener('visibilitychange', sync);
    window.addEventListener('pageshow', event => { if (event.persisted) sync(); });
    window.setInterval(sync, 2500);
    sync();
})();
