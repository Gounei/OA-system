'use strict';
FlowPage.register('date-range', ({signal, cleanup}) => {

    const period = document.querySelector('.request-period');
    if (!period) return;

    const hint = period.querySelector('#duration');
    const maxDays = Number(period.dataset.maxDays);
    const defaultHint = hint.textContent;
    const controls = Array.from(period.querySelectorAll('.date-control'), control => ({
        input: control.querySelector('input[name]'),
        picker: control.querySelector('.date-picker input')
    }));

    const [start, end] = controls;
    if (!start) return;

    function readDate(input) {
        const iso = input.value;
        if (iso.length !== 10 || iso.startsWith('0000')) return '';
        // 避免把 2 月 30 日等不存在的日期自动顺延到下个月。
        const date = new Date(iso);
        return Number.isFinite(date.getTime()) && date.toISOString().startsWith(iso) ? iso : '';
    }

    function update() {
        const from = readDate(start.input);
        if (!end) {
            start.input.setCustomValidity(start.input.value && !from ? '请输入有效日期，例如 2027-01-05' : '');
            start.input.dispatchEvent(new Event('validitychange', { bubbles: true }));
            return;
        }
        const to = readDate(end.input);
        const days = (Date.parse(to) - Date.parse(from)) / 86400000 + 1;
        const reversed = from && to && from > to;
        if (end.input.type === 'date') end.input.min = from;
        for (const { input } of [start, end]) {
            const date = input === start.input ? from : to;
            const message = input === end.input && reversed ? '结束日期不能早于开始日期'
                : input === end.input && days > maxDays ? '起止日期不能超过 ' + maxDays + ' 天'
                : input.value && !date ? '请输入有效日期，例如 2027-01-05' : '';
            input.setCustomValidity(message);
            input.dispatchEvent(new Event('validitychange', { bubbles: true }));
        }
        const typing = [start.input, end.input].includes(document.activeElement) && start.input.type === 'text';
        const text = days > 0 ? (period.dataset.schedule ? defaultHint : '共 ' + days + ' 天（含起止当天）')
            : typing ? '可直接输入 8 位数字，如 20270105。' : defaultHint;
        if (hint.textContent !== text) hint.textContent = text;
    }

    // 日历只在点击图标或按 Alt + ↓ 时打开，避免抢占手动输入的方向键。
    function calendar(input, picker, mask) {
        picker.parentElement.hidden = false;
        if (!window.AirDatepicker) {
            picker.addEventListener('click', () => {
                picker.min = input === end?.input ? readDate(start.input) : '';
                picker.value = readDate(input);
            });
            picker.addEventListener('input', () => { mask.value = picker.value; });
            return () => picker.showPicker?.();
        }
        picker.type = 'text';
        picker.readOnly = true;
        picker.setAttribute('aria-haspopup', 'dialog');
        const days = [...'日一二三四五六'];
        const months = Array.from({ length: 12 }, (_, i) => (i + 1) + '月');
        const localDay = iso => iso && new Date(iso + 'T00:00:00');
        const dialog = input.closest('dialog.work-dialog');
        const dp = new AirDatepicker(picker, {
            ...(dialog && {container: dialog}),
            locale: {
                days: days.map(d => '星期' + d), daysShort: days, daysMin: days,
                months, monthsShort: months, firstDay: 1, today: '今天', clear: '清空',
                dateFormat: 'yyyy-MM-dd', timeFormat: 'HH:mm'
            },
            navTitles: { days: 'yyyy 年 MMMM', months: 'yyyy 年' },
            showEvent: 'open-calendar', autoClose: true, toggleSelected: false,
            classes: 'oa-calendar',
            position({ $datepicker }) {
                const anchor = input.getBoundingClientRect();
                const x = Math.max(8, Math.min(anchor.left, innerWidth - $datepicker.offsetWidth - 8));
                const height = $datepicker.offsetHeight;
                const above = innerHeight - anchor.bottom < height + 12 && anchor.top > height + 12;
                const y = above ? anchor.top - height - 6 : Math.min(anchor.bottom + 6, innerHeight - height - 8);
                $datepicker.style.left = (dialog ? 0 : scrollX) + x + 'px';
                $datepicker.style.top = (dialog ? 0 : scrollY) + Math.max(8, y) + 'px';
            },
            onShow() { picker.setAttribute('aria-expanded', 'true'); },
            onHide() { picker.setAttribute('aria-expanded', 'false'); },
            onSelect({ formattedDate }) {
                mask.value = formattedDate || '';
                input.dispatchEvent(new Event('change', { bubbles: true }));
                if (dp.visible) dp.hide();
            }
        });

        if (dialog) {
            const hide = () => { if (dp.visible) dp.hide(); };
            dialog.addEventListener('close', hide);
            dialog.querySelector('.work-dialog-body')?.addEventListener('scroll', hide, {passive: true});
        }
        cleanup(() => dp.destroy());
        function open() {
            picker.focus({ preventScroll: true });
            const minDate = input === end?.input && localDay(readDate(start.input));
            const current = localDay(readDate(input));
            const selected = current && (!minDate || current >= minDate);
            const today = new Date();
            const buttons = ['clear'];
            if (!minDate || minDate <= today) {
                buttons.unshift({ content: '今天', onClick: calendar => calendar.selectDate(today) });
            }
            dp.update({ minDate: minDate || false, selectedDates: selected ? [current] : [], buttons }, { silent: true });
            dp.setCurrentView('days');
            dp.setViewDate(selected ? current : minDate || today);
            dp.show();
        }
        picker.addEventListener('click', open);
        return open;
    }

    for (const { input, picker } of controls) {
        if (!window.IMask) {
            input.addEventListener('input', update);
            continue;
        }
        input.type = 'text';
        input.inputMode = 'numeric';
        input.enterKeyHint = 'next';
        input.placeholder = '年-月-日';
        input.autocomplete = 'off';
        const mask = IMask(input, {
            // 反引号固定月、日的位置，改写年份或月份时后面的数字不会前移。
            mask: '0000-`m-`00',
            overwrite: true,
            // 只为一位月份补零。保留 13 等无效月份，由日期校验提示用户修改。
            autofix: 'pad',
            blocks: { m: { mask: IMask.MaskedRange, from: 0, to: 99 } },
            prepare: value => value.normalize('NFKC').trim().replace(/[年/月.]/g, '-').replace(/日$/, '')
                .replace(/^(\d{4}-\d{1,2})-(\d)$/, '$1-0$2')
        });
        cleanup(() => mask.destroy());
        function finishDay() {
            if (mask.value.length === 9) mask.value = mask.value.replace(/-(\d)$/, '-0$1');
        }

        const openCalendar = calendar(input, picker, mask);
        input.addEventListener('datechosen', event => { mask.value = event.detail; });
        mask.on('accept', update);
        input.addEventListener('focus', update);
        input.addEventListener('blur', () => {
            finishDay();
            update();
        });
        input.addEventListener('keydown', event => {
            if (event.isComposing) return;
            if (event.altKey && event.key === 'ArrowDown') {
                event.preventDefault();
                openCalendar();
            } else if (event.key === 'Enter') {
                event.preventDefault();
                finishDay();
                const next = input === start.input ? end?.input || input.form.elements.dueTime
                    : input.form.elements.reason || input.form.elements.notes;
                if (input.checkValidity()) next?.focus();
            }
        });
    }
    window.addEventListener('pageshow', update, {signal});
    update();
});
