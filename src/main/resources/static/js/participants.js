FlowPage.register('participants', ({cleanup}) => {
    const byId = id => document.getElementById(id);
    const form = byId('eventForm');
    const select = byId('guestIds');
    const dialog = byId('peopleDialog');
    const search = byId('findPeople');
    const selectedOnly = byId('onlySelected');
    const selected = new Map();
    const units = byId('peopleUnits').querySelectorAll('button');
    const more = byId('morePeople');
    const list = byId('peopleRows');
    let results = [];
    let page = 0;
    let request;
    let timer;
    cleanup(() => { clearTimeout(timer); request?.abort(); });
    const isMeeting = !!form.elements.roomId;
    const editingShared = !!form.elements.editing.value && form.elements.inviteParticipants.value === 'true';
    let department = '';
    let only = false;

    function node(tag, text, cls) {
        const el = document.createElement(tag);
        if (text) el.textContent = text;
        if (cls) el.className = cls;
        if (tag === 'button') el.type = 'button';
        return el;
    }

    function displayGuests() {
        const chosen = [...select.selectedOptions];
        form.elements.inviteParticipants.value = String(chosen.length > 0);
        const chips = chosen.map(option => {
            const chip = node('button', option.text);
            chip.title = option.dataset.unit + ' · ' + option.dataset.code;
            chip.setAttribute('aria-label', '移除' + option.text);
            chip.append(node('span', '×'));
            chip.onclick = () => {
                option.selected = false;
                select.dispatchEvent(new Event('change', { bubbles: true }));
                byId('openPeople').focus();
            };
            return chip;
        });
        byId('chosenPeople').replaceChildren(...chips);
        byId('visibilityHint').textContent = chosen.length
            ? '参与人可查看' + (isMeeting ? '议程' : '备注') + '和参与名单。'
            : editingShared ? '撤回后，原参与人将无法查看详情。'
            : isMeeting ? '未添加参与人，不发送邀请。' : '其他人仅可查看忙闲。';
        const submit = form.querySelector('[type=submit]');
        if (!chosen.length && editingShared) submit.textContent = '保存并撤回邀请';
        else if (!isMeeting) submit.textContent = chosen.length ? '保存并通知参与人' : '保存日程';
        else submit.textContent = chosen.length ? '保存并通知参会人' : '保存会议';
    }

    function draw() {
        const people = only ? [...selected.values()].filter(option =>
            !search.value.trim() || results.some(match => match.value === option.value)) : results;
        const rows = people.map(option => {
            const {name, unit, code, job} = option.dataset;
            const row = node('label');
            const check = node('input');
            check.type = 'checkbox';
            check.checked = selected.has(option.value);
            check.disabled = !check.checked && selected.size >= 50;
            check.onchange = () => {
                if (check.checked) selected.set(option.value, option);
                else selected.delete(option.value);
                if (only) draw();
                else {
                    for (const item of list.querySelectorAll('input')) item.disabled = !item.checked && selected.size >= 50;
                    selectedOnly.textContent = '已选 ' + selected.size + ' / 50';
                }
            };
            const info = node('span');
            info.append(node('strong', name), node('small', [unit, job, code].filter(Boolean).join(' · ')));
            row.append(node('span', name.charAt(0), 'avatar avatar-sm'), info, check);
            return row;
        });
        list.replaceChildren(...rows);
        for (const btn of units) btn.setAttribute('aria-pressed', String(!only && department === btn.dataset.unit));
        selectedOnly.setAttribute('aria-pressed', String(only));
        selectedOnly.textContent = only ? '显示全部' : '已选 ' + selected.size + ' / 50';
        byId('peopleEmpty').textContent = only && !selected.size ? '尚未选择参与人' : '没有匹配的同事';
        byId('peopleEmpty').hidden = !!rows.length;
    }

    async function load() {
        const current = request = new AbortController();
        more.disabled = true;
        try {
            const params = new URLSearchParams({q: search.value, page});
            if (department) params.set('dept', department);
            // 已选名单也由服务端匹配邮箱，不把员工邮箱下发给选人控件。
            if (only) params.set('include', [...selected.keys()].join(','));
            const data = await FlowUI.people('/api/people?' + params, current.signal);
            if (current.signal.aborted) return;
            for (const person of data.items) {
                const option = new Option(person.name, String(person.id));
                Object.assign(option.dataset, {name: person.name, code: person.code || '', unit: person.unit, job: person.job || ''});
                results.push(option);
            }
            more.hidden = !data.more;
            more.textContent = '加载更多';
            page++;
            draw();
        } catch {
            if (!current.signal.aborted) {
                more.hidden = false;
                more.textContent = '加载失败，重新加载';
            }
        } finally {
            if (request === current) more.disabled = false;
        }
    }

    function reset(delay = 0) {
        clearTimeout(timer);
        request?.abort();
        results = [];
        page = 0;
        more.hidden = true;
        list.parentElement.scrollTop = 0;
        draw();
        if (only && (!search.value.trim() || !selected.size)) return;
        byId('peopleEmpty').hidden = true;
        timer = setTimeout(load, delay);
    }

    for (const btn of units) btn.onclick = () => {
        department = btn.dataset.unit;
        only = false;
        reset();
    };
    more.onclick = load;
    byId('openPeople').onclick = () => {
        department = '';
        only = false;
        search.value = '';
        selected.clear();
        for (const option of select.selectedOptions) selected.set(option.value, option);
        reset();
        dialog.showModal();
        search.focus();
    };
    dialog.onclose = () => { clearTimeout(timer); request?.abort(); };
    byId('cancelPeople').onclick = byId('closePeople').onclick = () => dialog.close();
    selectedOnly.onclick = () => {
        only = !only;
        department = '';
        search.value = '';
        reset();
    };
    search.oninput = () => reset(180);
    byId('applyPeople').onclick = () => {
        select.replaceChildren(...selected.values());
        for (const option of select.options) option.selected = true;
        select.dispatchEvent(new Event('change', { bubbles: true }));
        dialog.close();
    };
    select.addEventListener('change', displayGuests);
    displayGuests();
});
