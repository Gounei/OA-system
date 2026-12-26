(() => {
    const byId = id => document.getElementById(id);
    const form = byId('eventForm');
    const select = byId('guestIds');
    const options = [...select.options];
    const dialog = byId('peopleDialog');
    const search = byId('findPeople');
    const selectedOnly = byId('onlySelected');
    const rows = new Map();
    const units = new Map();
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
            ? '保存后将通知 ' + chosen.length + ' 位同事。参与人可查看详情、备注和参与名单。'
            : editingShared ? '保存后将撤回全部邀请，原参与人将无法再查看详情。'
            : isMeeting ? '从公司通讯录选择同事，保存后发送邀请。' : '未添加参与人，仅自己可见。';
        if (!isMeeting) byId('scheduleHint').textContent = chosen.length
            ? '参与人可接受或拒绝邀请。修改时间或地点后，需要重新确认。'
            : '其他人查看忙闲时，只能看到你在该时段已有安排。';
        const submit = form.querySelector('[type=submit]');
        if (!chosen.length && editingShared) submit.textContent = '保存并撤回邀请';
        else if (!isMeeting) submit.textContent = chosen.length ? '保存并通知参与人' : '保存日程';
        else submit.textContent = chosen.length ? '保存并通知参会人' : '保存会议';
    }

    function filter() {
        const term = search.value.trim().toLowerCase();
        const count = options.filter(o => rows.get(o).check.checked).length;
        let visible = 0;
        for (const option of options) {
            const { row, check, index } = rows.get(option);
            row.hidden = (only ? !check.checked : department && department !== option.dataset.unit) || !index.includes(term);
            check.disabled = !check.checked && count >= 50;
            if (!row.hidden) visible++;
        }
        for (const [key, btn] of units) btn.setAttribute('aria-pressed', String(!only && key === department));
        selectedOnly.setAttribute('aria-pressed', String(only));
        selectedOnly.textContent = only ? '显示全部' : '已选 ' + count + ' / 50';
        byId('peopleEmpty').textContent = only && !count ? '尚未选择参与人' : '没有匹配的同事';
        byId('peopleEmpty').hidden = !!visible;
    }

    for (const key of ['', ...new Set(options.map(o => o.dataset.unit))]) {
        const btn = node('button', key || '全部部门');
        btn.onclick = () => {
            department = key;
            only = false;
            filter();
        };
        units.set(key, btn);
        byId('peopleUnits').append(btn);
    }
    for (const option of options) {
        const {name, unit, code, job} = option.dataset;
        const row = node('label');
        const check = node('input');
        check.type = 'checkbox';
        check.onchange = filter;
        const info = node('span');
        info.append(node('strong', name), node('small', [unit, job, code].filter(Boolean).join(' · ')));
        row.append(node('span', name.charAt(0), 'avatar avatar-sm'), info, check);
        rows.set(option, {row, check, index: Object.values(option.dataset).join(' ').toLowerCase()});
        byId('peopleRows').append(row);
    }
    byId('openPeople').onclick = () => {
        department = '';
        only = false;
        search.value = '';
        for (const option of options) rows.get(option).check.checked = option.selected;
        filter();
        dialog.showModal();
        byId('peopleRows').parentElement.scrollTop = 0;
        search.focus();
    };
    byId('cancelPeople').onclick = byId('closePeople').onclick = () => dialog.close();
    selectedOnly.onclick = () => {
        only = !only;
        department = '';
        search.value = '';
        filter();
    };
    search.oninput = filter;
    byId('applyPeople').onclick = () => {
        for (const option of options) option.selected = rows.get(option).check.checked;
        select.dispatchEvent(new Event('change', { bubbles: true }));
        dialog.close();
    };
    select.addEventListener('change', displayGuests);
    displayGuests();
})();
