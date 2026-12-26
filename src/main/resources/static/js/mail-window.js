'use strict';

// 只管理写信窗口，不读取或保存收件人、正文和草稿。
function createMailWindow($, onMinimize, signal) {
    const box = $('mailComposer'), header = box.querySelector('header'), title = $('mailRestore');
    const app = box.closest('#mailApp');
    const smaller = $('mailMinimize'), larger = $('mailExpand');
    const mobile = matchMedia('(max-width: 760px)');
    const key = 'flowoa.mail.window.v1.' + app.dataset.actor;
    const clamp = (n, min, max) => Math.max(min, Math.min(n, max));
    let saved, gesture;
    try {
        const value = JSON.parse(localStorage.getItem(key));
        if (value && ['x', 'y', 'width', 'height'].every(k => Number.isFinite(value[k]))
                && value.width > 0 && value.height > 0) saved = value;
    } catch { /* 隐私模式下仍可在本页移动和缩放。 */ }

    function limits() {
        const right = document.documentElement.clientWidth - 8;
        const bottom = window.innerHeight - 8;
        return {right, bottom, minWidth: Math.min(440, right - 8), minHeight: Math.min(380, bottom - 8)};
    }

    function initial() {
        const reader = app.querySelector('.mail-view');
        const width = clamp(reader.clientWidth - 40, 540, 704);
        const height = Math.min(660, Math.round(innerHeight * .8));
        return {x: document.documentElement.clientWidth - width - 20, y: innerHeight - height - 20, width, height};
    }

    function fit(rect) {
        const {right, bottom, minWidth, minHeight} = limits();
        const width = clamp(rect.width, minWidth, right - 8);
        const height = clamp(rect.height, minHeight, bottom - 8);
        return {x: clamp(rect.x, 8, right - width), y: clamp(rect.y, 8, bottom - height), width, height};
    }

    function paint(rect) {
        for (const k of ['x', 'y', 'width', 'height']) box.style.setProperty('--mail-' + k, rect[k] + 'px');
    }

    function remember(rect) {
        saved = rect;
        paint(rect);
        try { localStorage.setItem(key, JSON.stringify(rect)); } catch { /* 仅本页保留 */ }
    }

    function describe(button, label, symbol) {
        button.title = label;
        button.setAttribute('aria-label', label);
        button.querySelector('use').setAttribute('href', '/icons.svg#' + symbol);
    }

    function layout() {
        const mini = box.classList.contains('minimized'), expanded = box.classList.contains('expanded');
        describe(smaller, mini ? '展开写信窗口' : '最小化', mini ? 'mail-max' : 'mail-minus');
        describe(larger, expanded ? '还原窗口' : '最大化', expanded ? 'mail-restore' : 'mail-max');
        title.tabIndex = mini || !mobile.matches ? 0 : -1;
        if (mini) title.setAttribute('role', 'button');
        else title.removeAttribute('role');
        title.title = mini ? '展开写信窗口' : mobile.matches ? '' : expanded ? '双击还原' : '拖动移动，双击最大化';
        // 缩小浏览器时仅调整显示，不覆盖大屏上的原始布局。
        if (!box.hidden && !mini && !expanded && !mobile.matches) paint(fit(saved || initial()));
    }

    function restore() {
        box.classList.remove('minimized');
        layout();
    }
    function minimize() {
        if (box.classList.contains('minimized')) return restore();
        onMinimize();
        box.classList.add('minimized');
        layout();
    }
    function expand() {
        if (mobile.matches || box.classList.contains('minimized')) return;
        box.classList.toggle('expanded');
        layout();
    }
    function close() {
        cancel();
        box.classList.remove('expanded', 'minimized');
    }

    // 每次都以按下时的四条边为基准，越过最小尺寸时固定对边。
    function adjust(start, edge, dx, dy, bounds) {
        const {right, bottom, minWidth, minHeight} = bounds;
        const {x, y, width, height} = start;
        if (!edge) return {x: clamp(x + dx, 8, right - width), y: clamp(y + dy, 8, bottom - height), width, height};
        const left = edge.includes('w') ? clamp(x + dx, 8, x + width - minWidth) : x;
        const top = edge.includes('n') ? clamp(y + dy, 8, y + height - minHeight) : y;
        const end = edge.includes('e') ? clamp(x + width + dx, x + minWidth, right) : x + width;
        const base = edge.includes('s') ? clamp(y + height + dy, y + minHeight, bottom) : y + height;
        return {x: left, y: top, width: end - left, height: base - top};
    }

    function start(event) {
        if (gesture || !event.isPrimary || event.button !== 0 || mobile.matches ||
                box.matches('.minimized, .expanded') || event.target.closest('button')) return;
        // 保留输入框焦点，不让拖动变成失焦、选中文字或误选收件人。
        event.preventDefault();
        const handle = event.currentTarget;
        gesture = {handle, id: event.pointerId, edge: handle.dataset.edge, x: event.clientX, y: event.clientY,
            rect: box.getBoundingClientRect(), bounds: limits()};
        handle.setPointerCapture(event.pointerId);
        box.classList.add('arranging');
    }
    function move(event) {
        if (event.pointerId !== gesture?.id) return;
        const dx = event.clientX - gesture.x, dy = event.clientY - gesture.y;
        if (!gesture.next && Math.max(Math.abs(dx), Math.abs(dy)) < 3) return;
        gesture.next = adjust(gesture.rect, gesture.edge, dx, dy, gesture.bounds);
        paint(gesture.next);
    }
    function end(commit) {
        if (!gesture) return;
        const {next, handle, id} = gesture;
        gesture = null;
        box.classList.remove('arranging');
        if (handle.hasPointerCapture(id)) handle.releasePointerCapture(id);
        if (commit && next) remember(next);
        else if (next) layout();
    }
    function cancel() { end(false); }

    for (const edge of ['n', 'e', 's', 'w', 'nw', 'ne', 'sw', 'se']) {
        const handle = document.createElement('span');
        handle.dataset.edge = edge;
        handle.setAttribute('aria-hidden', 'true');
        handle.addEventListener('pointerdown', start);
        box.append(handle);
    }
    header.addEventListener('pointerdown', start);
    box.addEventListener('pointermove', move);
    box.addEventListener('pointerup', event => {
        if (event.pointerId !== gesture?.id) return;
        move(event);
        end(true);
    });
    for (const name of ['pointercancel', 'lostpointercapture']) {
        box.addEventListener(name, event => { if (event.pointerId === gesture?.id) cancel(); });
    }
    window.addEventListener('blur', cancel, {signal});
    window.addEventListener('resize', () => { cancel(); layout(); }, {signal});
    document.addEventListener('keydown', event => {
        if (!gesture || event.key !== 'Escape') return;
        event.preventDefault();
        event.stopPropagation();
        cancel();
    }, {capture: true, signal});

    header.addEventListener('click', event => {
        if (box.classList.contains('minimized') && !event.target.closest('button')) restore();
    });
    header.addEventListener('dblclick', event => {
        if (!event.target.closest('button')) expand();
    });
    title.addEventListener('keydown', event => {
        const mini = box.classList.contains('minimized');
        if ((event.key === 'Enter' || (mini && event.key === ' ')) && !event.ctrlKey && !event.metaKey) {
            event.preventDefault();
            if (mini) restore(); else expand();
            return;
        }
        if (mini || mobile.matches || box.classList.contains('expanded')) return;
        const step = {ArrowLeft: [-16, 0], ArrowRight: [16, 0], ArrowUp: [0, -16], ArrowDown: [0, 16]}[event.key];
        if (!step) return;
        event.preventDefault();
        remember(adjust(box.getBoundingClientRect(), event.shiftKey ? 'se' : '', ...step, limits()));
    });
    smaller.onclick = minimize;
    larger.onclick = expand;
    return {minimize, restore, close};
}
