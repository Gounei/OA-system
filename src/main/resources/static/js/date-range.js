(function () {
    'use strict';

    const period = document.querySelector('.request-period');
    if (!period) return;

    const hint = period.querySelector('#duration');
    const defaultHint = hint.textContent;
    const [start, end] = Array.from(period.querySelectorAll('.date-control'), control => ({
        input: control.querySelector('input[name]'),
        picker: control.querySelector('.date-picker input')
    }));

    function readDate(input) {
        const iso = input.value;
        if (iso.length !== 10 || iso.startsWith('0000')) return '';
        // 避免把 2 月 30 日等不存在的日期自动顺延到下个月。
        const date = new Date(iso);
        return Number.isFinite(date.getTime()) && date.toISOString().startsWith(iso) ? iso : '';
    }

    function update() {
        const from = readDate(start.input);
        const to = readDate(end.input);
        const reversed = from && to && from > to;
        start.picker.value = from;
        end.picker.min = from;
        end.picker.value = reversed ? '' : to;
        if (end.input.type === 'date') end.input.min = from;

        let error = '';
        for (const { input, picker } of [start, end]) {
            const message = input === end.input && reversed ? '结束日期不能早于开始日期'
                : input.value && !picker.value ? '请输入有效日期，例如 2027-01-05' : '';
            input.setCustomValidity(message);
            const show = !!message && (document.activeElement !== input || input.value.length === 10);
            input.classList.toggle('is-invalid', show);
            input.setAttribute('aria-invalid', String(show));
            if (show && !error) error = message;
        }

        const days = (end.picker.valueAsNumber - start.picker.valueAsNumber) / 86400000 + 1;
        const typing = period.contains(document.activeElement) && document.activeElement.type === 'text';
        const text = error || (Number.isFinite(days) ? '共 ' + days + ' 天（含起止当天）'
            : typing ? '可直接输入 8 位数字，如 20270105。' : defaultHint);
        hint.classList.toggle('text-danger', !!error);
        if (hint.textContent !== text) hint.textContent = text;
    }

    for (const { input, picker } of [start, end]) {
        if (!window.IMask) {
            input.addEventListener('input', update);
            continue;
        }
        input.type = 'text';
        input.inputMode = 'numeric';
        input.enterKeyHint = 'next';
        input.placeholder = '年-月-日';
        input.autocomplete = 'off';
        picker.parentElement.hidden = false;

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
        function finishDay() {
            if (mask.value.length === 9) mask.value = mask.value.replace(/-(\d)$/, '-0$1');
        }

        mask.on('accept', update);
        input.addEventListener('focus', update);
        input.addEventListener('blur', () => {
            finishDay();
            update();
        });
        input.addEventListener('keydown', event => {
            if (event.isComposing) return;
            if (event.altKey && event.key === 'ArrowDown' && picker.showPicker) {
                event.preventDefault();
                picker.showPicker();
            } else if (event.key === 'Enter') {
                event.preventDefault();
                finishDay();
                if (input.reportValidity()) (input === start.input ? end.input : input.form.elements.reason).focus();
            }
        });
        picker.addEventListener('input', () => { mask.value = picker.value; });
    }
    window.addEventListener('pageshow', update);
    update();
})();
