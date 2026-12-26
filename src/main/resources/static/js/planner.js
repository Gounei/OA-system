(() => {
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

    for (const field of [fields.startTime, fields.endTime]) {
        if (window.IMask) IMask(field, { mask: '00:00', overwrite: true, prepare: v => v.normalize('NFKC') });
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

    function update() {
        clearTimeout(timer);
        request?.abort();
        const allDay = fields.allDay?.checked === true;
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
        const minutes = (Date.parse(b) - Date.parse(a)) / 60000 + (allDay ? 1440 : 0);
        summary.textContent = '';
        hint.textContent = '';
        const people = optionMap(guestSelect);
        const selected = [...guestSelect?.selectedOptions || []].map(o => Number(o.value));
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
            const body = new FormData(form);
            for (const key of ['notes', 'title', 'location']) body.delete(key);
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
                for (const btn of roomButtons) {
                    const id = btn.dataset.room;
                    const full = Number(rooms.get(id).dataset.capacity) < selected.length + 1;
                    const taken = data.occupied.includes(Number(id));
                    btn.querySelector('strong').textContent = taken ? '已预订' : full ? '容量不足' : '空闲';
                    btn.disabled = taken || full;
                    if (btn.disabled && roomSelect.value === id) {
                        hint.textContent += '。请更换会议室或时间';
                        hint.classList.add('conflicting');
                    }
                }
            } catch {
                if (!signal.aborted) hint.textContent = '暂时无法查询忙闲，保存时将再次核对会议室。';
            }
        }, 180);
    }

    for (const name of ['input', 'change', 'validitychange']) form.addEventListener(name, event => {
        if (['allDay', 'startDate', 'endDate', 'startTime', 'endTime', 'guestIds', 'roomId'].includes(event.target.name)) update();
    });
    update();
})();
