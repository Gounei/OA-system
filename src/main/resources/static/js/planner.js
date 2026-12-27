FlowPage.register('planner', ({signal, cleanup}) => {
    const form = document.getElementById('eventForm');
    const fields = form.elements;
    const guestSelect = fields.guestIds;
    const roomSelect = fields.roomId;
    const submit = form.querySelector('[type="submit"]');
    const approval = document.getElementById('roomApproval');
    const pendingChange = document.querySelector('#pendingChange [role="status"]');
    const changeWarning = pendingChange?.textContent;
    const releaseHint = document.getElementById('roomReleaseHint');
    const roomOnly = fields.roomOnly?.value === 'true';
    const flow = document.getElementById('roomFlow');
    const original = approval?.dataset;
    const originalGuests = new Set(original?.originalGuests?.split(',').filter(Boolean).map(Number));
    const editingShared = !!fields.editing.value && fields.inviteParticipants.value === 'true';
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
        if (mobile.matches) (approval || form.querySelector('.form-actions')).before(assistant);
        else form.append(assistant);
    };
    mobile.addEventListener('change', positionAssistant, {signal});
    positionAssistant();
    const masks = new Map();
    let search;
    cleanup(() => { clearTimeout(timer); request?.abort(); search?.abort(); });

    function availabilityFields() {
        const data = new FormData(form);
        for (const key of ['notes', 'title', 'location', 'roomOnly', 'submissionId', 'previousId', 'flowRevision']) data.delete(key);
        // 已选会议室若被占用，浏览器会从 FormData 略过禁用项。查找空闲时段仍需指定该会议室。
        if (roomSelect?.value) data.set('roomId', roomSelect.value);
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

    function refreshError(field) {
        if (field.classList.contains('is-invalid')) {
            field.dispatchEvent(new CustomEvent('validitychange', {bubbles: true, detail: 'planner'}));
        }
    }

    let occupied, roomPeriod;
    function updateRooms(count) {
        if (!roomSelect) return;
        const control = roomSelect.tomselect;
        let conflict = '';
        for (const btn of roomButtons) {
            const id = btn.dataset.room;
            const option = rooms.get(id);
            const full = Number(option.dataset.capacity) < count;
            const reason = full ? '容量不足' : occupied?.has(Number(id)) ? '已预订' : '';
            const chosen = roomSelect.value === id;
            btn.classList.toggle('chosen', chosen);
            btn.querySelector('strong').textContent = reason || (occupied ? '空闲' : '—');
            btn.disabled = !!reason || !occupied;
            if (chosen && reason) {
                conflict = full ? '会议室容量不足，请更换会议室' : '会议室已预订，请更换会议室或时间';
                if (full) options.hidden = true;
            }
            if (option.dataset.reason === reason) continue;
            option.dataset.reason = reason;
            option.disabled = !!reason;
            if (control) {
                const text = option.text + (reason ? ' · ' + reason : '');
                control.updateOption(id, {...control.options[id], text, disabled: !!reason});
            }
        }
        roomSelect.setCustomValidity(conflict);
        refreshError(roomSelect);
        return conflict;
    }

    // 以服务器返回的原安排为基准，避免校验失败后把未生效的改签内容当成原会议。
    function needsApproval(selected) {
        if (roomOnly || fields.previousId?.value) return true;
        if (!roomSelect?.value) return false;
        return roomSelect.value !== original.originalRoom
            || fields.startDate.value + ' ' + fields.startTime.value !== original.originalStart
            || fields.endDate.value + ' ' + fields.endTime.value !== original.originalEnd
            || selected.length !== originalGuests.size || selected.some(id => !originalGuests.has(id));
    }

    function updateSubmission(selected, review) {
        if (approval) approval.hidden = !review || !!pendingChange;
        if (releaseHint) releaseHint.hidden = !!roomSelect.value;
        if (pendingChange) {
            // 原会资料可保存，第二份改签则需要先撤回当前申请。
            pendingChange.textContent = review ? '请先撤回当前改签，再提交新的预约。' : changeWarning;
            submit.disabled = review;
            submit.textContent = review ? '提交审批' : '保存会议';
            return;
        }
        submit.disabled = review && (!flow || !roomButtons.length);
        if (!review) {
            if (!selected.length && editingShared) submit.textContent = '保存并撤回邀请';
            else if (!roomSelect) submit.textContent = selected.length ? '保存并通知参与人' : '保存日程';
            else submit.textContent = selected.length ? '保存并通知参会人' : '保存会议';
            return;
        }
        submit.textContent = '提交审批';
        if (!flow) return;
        const threshold = Number(flow.dataset.threshold);
        const people = selected.length + 1;
        const high = threshold > 0 && people >= threshold;
        let count = 0;
        for (const item of flow.children) {
            item.hidden = item.dataset.route === (high ? 'LOW' : 'HIGH');
            if (!item.hidden) count++;
        }
        const condition = threshold > 0 ? '参会 ' + people + ' 人，满 ' + threshold + ' 人加审 · ' : '';
        document.getElementById('roomRouteLabel').textContent = condition + '共 ' + count + ' 级';
        const hold = fields.editing.value ? '审批期间保留原会议安排，暂留所选时段。' : '审批期间暂留所选时段。';
        const publish = fields.editing.value ? '通过后更新会议' : '通过后写入日历';
        document.getElementById('roomApprovalNote').textContent = hold + publish + (selected.length || originalGuests.size ? '并通知参会人。' : '。');
    }

    const expiredMessage = '会议或有参与人的日程须在当前时间之后结束';
    let lastQuery;
    function update() {
        const allDay = fields.allDay?.checked === true;
        const selected = [...guestSelect?.selectedOptions || []].map(o => Number(o.value));
        const first = fields.startDate.value;
        const last = fields.endDate.value;
        const a = first + 'T' + (allDay ? '00:00' : fields.startTime.value);
        const b = last + 'T' + (allDay ? '00:00' : fields.endTime.value);
        // 全天日程含结束当天，按北京时间次日零点结束。
        const end = Date.parse(b + ':00+08:00') + (allDay ? 86400000 : 0);
        const start = Date.parse(a + ':00+08:00');
        const minutes = (end - start) / 60000;
        const review = needsApproval(selected);
        const now = Date.now();
        const started = review && start <= now;
        const expired = (!!roomSelect || selected.length > 0) && end <= now;
        const endDateValid = fields.endDate.validity.valid || fields.endDate.validationMessage === expiredMessage;
        if (endDateValid) {
            fields.endDate.setCustomValidity(allDay && expired ? expiredMessage : '');
            refreshError(fields.endDate);
        }
        // 日期输入在获得和失去焦点时都会校验，未发生变化时保留正在点击的时段按钮。
        const query = JSON.stringify([fields.startDate.value, fields.startDate.validity.valid,
            fields.endDate.value, endDateValid, fields.startTime.value, fields.endTime.value,
            allDay, selected, roomSelect?.value, fields.inviteParticipants?.value, started, expired]);
        if (query === lastQuery) return;
        lastQuery = query;
        updateSubmission(selected, review);
        if (roomSelect) {
            fields.location.required = !roomOnly && !roomSelect.value;
            fields.location.placeholder = fields.location.required ? '未选会议室时必填' : '选填';
            fields.location.dataset.requiredMessage = fields.location.required ? '请选择会议室，或填写地点或会议链接' : '';
            refreshError(fields.location);
        }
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
        summary.textContent = '';
        hint.textContent = '';
        const people = optionMap(guestSelect);
        if (roomPeriod !== a + '/' + b) {
            roomPeriod = a + '/' + b;
            occupied = null;
        }
        updateRooms(selected.length + 1);
        const validRange = valid && fields.startDate.validity.valid && endDateValid && Number.isFinite(minutes);
        if (validRange && started) {
            hint.textContent = '预约开始时间已过，请调整会议时间';
            fields.startTime.setCustomValidity(hint.textContent);
            hint.classList.add('conflicting');
        } else if (validRange && (minutes <= 0 || expired)) {
            hint.textContent = minutes <= 0 ? '结束时间须晚于开始时间' : expiredMessage;
            if (!allDay) fields.endTime.setCustomValidity(hint.textContent);
            hint.classList.add('conflicting');
        }
        refreshError(fields.startTime);
        refreshError(fields.endTime);
        if (!validRange || minutes <= 0 || started || expired) return;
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
                if (options) options.hidden = minutes > 270 || !(selected.length || roomSelect.value || names.length);
                occupied = new Set(data.occupied);
                const roomConflict = updateRooms(selected.length + 1);
                const busy = names.length ? names.join('、') + ' 在此时段已有安排' : '';
                hint.textContent = [busy, roomConflict].filter(Boolean).join('。') || '所选时段暂无日程冲突';
                hint.classList.toggle('conflicting', !!(busy || roomConflict));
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
        if (event.detail === 'planner') return;
        if (['allDay', 'startDate', 'endDate', 'startTime', 'endTime', 'guestIds', 'roomId'].includes(event.target.name)) update();
    });
    form.addEventListener('submit', event => {
        update();
        if (!form.reportValidity()) event.preventDefault();
    });
    window.addEventListener('pageshow', event => {
        if (event.persisted) {
            lastQuery = null;
            update();
        }
    }, {signal});
    update();
});
