FlowPage.register('planner', ({signal, cleanup}) => {
    const form = document.getElementById('eventForm');
    const fields = form.elements;
    const guestSelect = fields.guestIds;
    const roomSelect = fields.roomId;
    const hint = document.getElementById('slotHint');
    const summary = document.getElementById('slotSummary');
    const roomButtons = [...form.querySelectorAll('[data-room]')];
    const optionMap = select => new Map([...select?.options || []].map(o => [o.value, o]));
    const rooms = optionMap(roomSelect);
    let request;
    let timer;
    const options = document.getElementById('meetingOptions');
    const suggest = document.getElementById('suggestTimes');
    const slots = document.getElementById('suggestedTimes');
    // 小屏把忙闲与备选时段放在提交按钮之前，选择时间后仍复用同一份表单。
    const mobile = matchMedia('(max-width: 900px)');
    const assistant = form.querySelector('.slot-check');
    const positionAssistant = () => {
        if (mobile.matches) form.querySelector('.form-actions').before(assistant);
        else form.append(assistant);
    };
    mobile.addEventListener('change', positionAssistant, {signal});
    positionAssistant();
    const masks = new Map();
    let search;
    cleanup(() => { clearTimeout(timer); request?.abort(); search?.abort(); });

    function availabilityFields() {
        const data = new FormData(form);
        for (const key of ['notes', 'title', 'location']) data.delete(key);
        return data;
    }

    function applySlot(slot) {
        for (const date of [fields.startDate, fields.endDate]) {
            if (window.IMask) date.dispatchEvent(new CustomEvent('datechosen', {detail: slot.date}));
            else {
                date.value = slot.date;
                date.dispatchEvent(new Event('input', {bubbles: true}));
            }
            date.dispatchEvent(new Event('change', {bubbles: true}));
        }
        for (const [field, value] of [[fields.startTime, slot.start], [fields.endTime, slot.end]]) {
            const time = value.slice(0, 5);
            if (masks.has(field)) masks.get(field).value = time;
            else field.value = time;
            field.dispatchEvent(new Event('change', {bubbles: true}));
        }
        // 即使选中的就是表单当前时段，仍需重新核对最新占用并收起建议。
        lastQuery = null;
        update();
        if (!mobile.matches) fields.startTime.focus();
        else fields.startTime.scrollIntoView({block: 'center'});
    }

    suggest?.addEventListener('click', async () => {
        if (!slots.hidden) {
            search?.abort();
            suggest.setAttribute('aria-expanded', 'false');
            slots.hidden = true;
            return;
        }
        const current = search = new AbortController();
        suggest.setAttribute('aria-expanded', 'true');
        slots.hidden = false;
        slots.textContent = '正在查找…';
        try {
            const result = await fetch('/calendar/suggestions', {
                method: 'POST', body: availabilityFields(), signal: current.signal
            });
            const data = await result.json();
            if (current.signal.aborted) return;
            if (!result.ok || String(data.actor) !== form.dataset.actor) {
                slots.textContent = data.error || '登录状态已变化，请刷新页面';
                return;
            }
            if (!data.options.length) {
                slots.textContent = '所选时间起 7 天内无共同空闲时段，请调整时长或会议室。';
                return;
            }
            const buttons = data.options.map(slot => {
                const button = document.createElement('button');
                const date = new Date(slot.date + 'T12:00:00');
                const label = (date.getMonth() + 1) + '月' + date.getDate() + '日 周' + '日一二三四五六'[date.getDay()];
                button.type = 'button';
                const caption = document.createElement('span');
                caption.textContent = label;
                const time = document.createElement('span');
                time.textContent = slot.start.slice(0, 5) + ' – ' + slot.end.slice(0, 5);
                const action = document.createElement('span');
                action.textContent = '选用';
                button.append(caption, time, action);
                button.onclick = () => applySlot(slot);
                return button;
            });
            slots.replaceChildren(...buttons);
        } catch {
            if (!current.signal.aborted) slots.textContent = '未能获取空闲时间，请稍后重试';
        }
    });

    for (const field of [fields.startTime, fields.endTime]) {
        if (window.IMask) masks.set(field, IMask(field, { mask: '00:00', overwrite: true, prepare: v => v.normalize('NFKC') }));
    }

    for (const btn of roomButtons) {
        btn.addEventListener('click', () => roomSelect.tomselect.setValue(btn.dataset.room));
    }

    const scheduleHint = document.getElementById('scheduleHint');
    if (scheduleHint) {
        const timeAndPlace = () => {
            const allDay = fields.allDay?.checked === true;
            return [fields.startDate.value, fields.endDate.value, allDay,
                allDay ? '' : fields.startTime.value, allDay ? '' : fields.endTime.value,
                roomSelect?.value, fields.location.value.trim()].join('|');
        };
        const original = timeAndPlace();
        // 校验失败回显的是提交值，不能用它推断原安排是否已变更。
        const retry = !!form.querySelector('[role="alert"]');
        scheduleHint.textContent = retry ? '若更改时间或地点，原参与人需重新确认。' : '时间或地点已变更，原参与人需重新确认。';
        const check = () => {
            const hasExisting = [...guestSelect.selectedOptions].some(option => option.defaultSelected);
            scheduleHint.hidden = !hasExisting || (!retry && timeAndPlace() === original);
        };
        for (const event of ['input', 'change', 'validitychange']) form.addEventListener(event, check);
        check();
    }

    let lastQuery;
    function update() {
        const allDay = fields.allDay?.checked === true;
        const selected = [...guestSelect?.selectedOptions || []].map(o => Number(o.value));
        // 日期输入在获得和失去焦点时都会校验，未发生变化时保留正在点击的时段按钮。
        const query = JSON.stringify([fields.startDate.value, fields.startDate.validity.valid,
            fields.endDate.value, fields.endDate.validity.valid, fields.startTime.value, fields.endTime.value,
            allDay, selected, roomSelect?.value, fields.inviteParticipants?.value]);
        if (query === lastQuery) return;
        lastQuery = query;
        if (roomSelect) fields.location.placeholder = roomSelect.value ? '选填' : '未选会议室时必填';
        clearTimeout(timer);
        request?.abort();
        search?.abort();
        if (options) {
            options.hidden = slots.hidden = true;
            suggest.setAttribute('aria-expanded', 'false');
        }
        form.querySelector('.request-period').classList.toggle('all-day', allDay);
        let valid = true;
        for (const field of [fields.startTime, fields.endTime]) {
            field.closest('.time-box').hidden = allDay;
            field.required = !allDay;
            const invalid = !allDay && !/^([01]\d|2[0-3]):[0-5]\d$/.test(field.value);
            field.setCustomValidity(invalid ? '请输入有效时间，例如 09:30' : '');
            if (invalid) valid = false;
        }
        const first = fields.startDate.value;
        const last = fields.endDate.value;
        const a = first + 'T' + (allDay ? '00:00' : fields.startTime.value);
        const b = last + 'T' + (allDay ? '00:00' : fields.endTime.value);
        // 表单采用北京时间，避免浏览器所在地区切换夏令时时改变会议时长。
        const minutes = (Date.parse(b + ':00+08:00') - Date.parse(a + ':00+08:00')) / 60000 + (allDay ? 1440 : 0);
        summary.textContent = '';
        hint.textContent = '';
        const people = optionMap(guestSelect);
        for (const btn of roomButtons) {
            btn.classList.toggle('chosen', btn.dataset.room === roomSelect.value);
            btn.querySelector('strong').textContent = '—';
            btn.disabled = true;
        }
        if (!valid || !fields.startDate.validity.valid || !fields.endDate.validity.valid || !Number.isFinite(minutes)) return;
        if (minutes <= 0) {
            hint.textContent = '结束时间须晚于开始时间';
            return;
        }
        summary.textContent = (first === last ? first : first + ' 至 ' + last) + ' · ' +
            (allDay ? minutes / 1440 + ' 天' : (Math.floor(minutes / 60) ? Math.floor(minutes / 60) + ' 小时 ' : '') +
                (minutes % 60 ? minutes % 60 + ' 分钟' : '')) +
            (selected.length || roomSelect ? ' · 共 ' + (selected.length + 1) + ' 人' : '');
        timer = setTimeout(async () => {
            request = new AbortController();
            const {signal} = request;
            const body = availabilityFields();
            try {
                const response = await fetch('/calendar/availability', {method: 'POST', signal, body});
                const data = await response.json();
                if (signal.aborted) return;
                if (!response.ok) {
                    hint.textContent = data.error || '请检查时间';
                    return;
                }
                const names = data.busy.map(id => String(id) === form.dataset.actor ? '你' :
                    people.get(String(id))?.dataset.name || '参与人');
                hint.textContent = names.length ? names.join('、') + ' 在此时段已有安排' : '所选时段暂无日程冲突';
                hint.classList.toggle('conflicting', names.length > 0);
                if (options) options.hidden = minutes > 270 || !(selected.length || roomSelect.value || names.length);
                for (const btn of roomButtons) {
                    const id = btn.dataset.room;
                    const full = Number(rooms.get(id).dataset.capacity) < selected.length + 1;
                    const taken = data.occupied.includes(Number(id));
                    btn.querySelector('strong').textContent = taken ? '已预订' : full ? '容量不足' : '空闲';
                    btn.disabled = taken || full;
                    if (btn.disabled && roomSelect.value === id) {
                        if (full) options.hidden = true;
                        hint.textContent += full ? '。会议室容量不足' : '。请更换会议室或时间';
                        hint.classList.add('conflicting');
                    }
                }
            } catch {
                if (!signal.aborted) {
                    lastQuery = null;
                    hint.textContent = roomSelect?.value
                        ? '暂时无法查询忙闲，保存时将核对会议室。' : '暂时无法查询忙闲，请稍后重试。';
                }
            }
        }, 180);
    }

    for (const name of ['input', 'change', 'validitychange']) form.addEventListener(name, event => {
        if (['allDay', 'startDate', 'endDate', 'startTime', 'endTime', 'guestIds', 'roomId'].includes(event.target.name)) update();
    });
    window.addEventListener('pageshow', event => {
        if (event.persisted) {
            lastQuery = null;
            update();
        }
    }, {signal});
    update();
});
