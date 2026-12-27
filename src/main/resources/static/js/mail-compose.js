'use strict';
function createMailComposer({$, state, request, toast, icon, element, size, fullNames, date, onEdit,
    signal, cleanup, beforeLeave}) {
    const box = $('mailComposer'), picker = $('mailPicker'), suggestions = $('mailSuggestions');
    const {restore, minimize, close: closeWindow} = createMailWindow($, () => { suggestions.hidden = true; }, signal);
    const inputs = {to: $('mailTo'), cc: $('mailCc')};
    let draft, timer, busy = false, picking, chosen, matches = [], highlight = 0;
    const address = p => p.email.toLowerCase();
    const maxRecipients = 50;
    const limitMessage = '收件人和抄送人合计不能超过 ' + maxRecipients + ' 人';
    const otherKind = kind => kind === 'to' ? 'cc' : 'to';
    const personName = p => p.name || p.email;
    let directoryRows = [], nextPage = 0, directoryVersion = 0, searchTimer, suggestionTimer, suggestionVersion = 0;
    const resolving = {};
    let validating = false;
    cleanup(() => {
        clearTimeout(timer);
        clearTimeout(searchTimer);
        clearTimeout(suggestionTimer);
        directoryVersion++;
        suggestionVersion++;
        closeWindow();
    });
    const uid = () => Array.from(crypto.getRandomValues(new Uint32Array(4)), n => n.toString(16)).join('-');
    function error(message = '') {
        $('mailEditError').textContent = message;
        $('mailEditError').hidden = !message;
    }
    function changed() {
        if (signal.aborted) return;
        error();
        draft.revision++;
        draft.requestId = uid();
        $('mailSaveState').textContent = '';
        clearTimeout(timer);
        timer = setTimeout(() => save().catch(e => error(e.message)), 1300);
    }

    function payload() {
        return {draftId: draft.id, requestId: draft.requestId, subject: $('mailSubject').value,
            body: $('mailBody').value, to: draft.to.map(address), cc: draft.cc.map(address),
            blobs: draft.files.map(file => file.blobId)};
    }
    function summary(folder) {
        return {folder, to: [...draft.to], cc: [...draft.cc], from: [state.self], subject: $('mailSubject').value,
            preview: $('mailBody').value.slice(0, 250), seen: true, date: new Date().toISOString(),
            hasAttachment: draft.files.length > 0};
    }
    function empty() {
        const m = payload();
        return !m.draftId && !m.subject && !m.body && !m.to.length && !m.cc.length && !m.blobs.length;
    }
    function pendingText() { return Object.values(inputs).some(i => i.value.trim()); }

    // 同一窗口只允许一次写入。若保存途中继续编辑，等到拿到新草稿和附件编号再提交下一版。
    async function save() {
        if (!draft || draft.uploading) return;
        while (draft?.saving) await draft.saving;
        if (!draft || draft.saved === draft.revision || empty()) return;
        const version = draft.revision, previous = draft.id, message = summary('drafts');
        const files = [...draft.files];
        $('mailSaveState').textContent = '正在保存…';
        draft.saving = request('drafts', 'POST', payload()).then(result => {
            draft.id = result.id;
            draft.saved = version;
            files.forEach((file, index) => {
                if (result.attachments[index]) Object.assign(file, result.attachments[index]);
            });
            $('mailSaveState').textContent = version === draft.revision && !pendingText() ? '已保存' : '';
            onEdit({action: 'save', previous, message: {...message, id: result.id}});
        }).catch(e => {
            $('mailSaveState').textContent = '保存失败';
            throw e;
        }).finally(() => draft.saving = null);
        return draft.saving;
    }

    function setBusy(on) {
        busy = on;
        box.querySelectorAll('button, input, textarea').forEach(field => field.disabled = on);
    }
    function finish() {
        clearTimeout(timer);
        box.hidden = true;
        closeWindow();
        suggestions.hidden = true;
        draft = null;
        setBusy(false);
        clearTimeout(suggestionTimer);
        suggestionVersion++;
    }
    function confirmAction(title, action) {
        if (signal.aborted) return false;
        const dialog = $('mailConfirm');
        $('mailQuestion').textContent = title;
        $('mailConfirmOk').textContent = action;
        $('mailConfirmOk').classList.toggle('danger', action === '丢弃');
        return new Promise(resolve => {
            $('mailCancel').onclick = () => dialog.close('cancel');
            $('mailConfirmOk').onclick = () => dialog.close('ok');
            dialog.returnValue = '';
            dialog.onclose = () => resolve(dialog.returnValue === 'ok');
            dialog.showModal();
        });
    }

    async function complete(action) {
        if (!draft || busy || validating) return false;
        if (draft.uploading) { error('附件正在上传，请稍候'); return false; }
        const discard = action === 'discard', send = action === 'send';
        error();
        if (!discard) {
            validating = true;
            try {
                for (const key of ['to', 'cc']) {
                    if (!await acceptText(key)) {
                        inputs[key].focus();
                        if ($('mailEditError').hidden) error('请核对收件人，从通讯录选择已开通邮箱的同事');
                        return false;
                    }
                }
            } finally { validating = false; }
        }
        if (send && !draft.to.length) {
            inputs.to.focus();
            error('请选择收件人');
            return false;
        }
        if (send && !$('mailSubject').value.trim() && !$('mailBody').value.trim() && !draft.files.length) {
            error('请填写主题、正文或添加附件');
            return false;
        }
        if (send && !$('mailSubject').value.trim() && !await confirmAction('不填写主题，直接发送？', '发送')) return false;
        if (discard && (!empty() || pendingText()) && !await confirmAction('丢弃这封草稿？', '丢弃')) return false;
        setBusy(true);
        clearTimeout(timer);
        try {
            while (draft?.saving) await draft.saving;
            if (discard) {
                if (draft.id) {
                    await request('drafts/' + encodeURIComponent(draft.id), 'DELETE');
                    onEdit({action: 'discard', previous: draft.id});
                }
            } else if (send) {
                $('mailSaveState').textContent = '正在发送…';
                const result = await request('send', 'POST', payload());
                onEdit({action: 'send', previous: draft.id, message: {...summary('sent'), id: result.id}});
                toast('邮件已发送');
            } else {
                await save();
                if (draft.id) toast('已存入草稿箱');
            }
            finish();
            return true;
        } catch (e) {
            setBusy(false);
            $('mailSaveState').textContent = '';
            error(e.message);
            return false;
        }
    }

    function active(id) {
        if (!draft || (id && draft.id !== id)) return false;
        restore();
        $('mailBody').focus();
        return true;
    }
    async function edit(message) {
        if (busy || validating || signal.aborted) return;
        if (draft) {
            if (!message || (message.id && message.id === draft.id)) return restore();
            if (!await complete('save')) return;
        }
        draft = {id: message?.id || null, to: message?.to || [], cc: message?.cc || [],
            files: message?.attachments || [], saved: 0, revision: 0, requestId: uid()};
        $('mailBody').value = message?.body || '';
        $('mailSubject').value = message?.subject || '';
        $('mailSaveState').textContent = '';
        $('mailRestore').textContent = message?.id ? '编辑草稿' : '写邮件';
        inputs.to.value = inputs.cc.value = '';
        error();
        setCc(draft.cc.length > 0);
        renderTags();
        renderFiles();
        box.hidden = false;
        restore();
        (draft.to.length ? $('mailBody') : inputs.to).focus();
    }

    async function respond(original, mode) {
        if (busy) return;
        const forward = mode === 'forward';
        const subject = (forward ? '转发：' : '回复：') +
            (original.subject || '（无主题）').replace(forward ? /^(转发：|Fwd:\s*)/i : /^(回复：|Re:\s*)/i, '');
        const self = state.self.email;
        const unique = new Map();
        const participants = mode === 'all' ? [...original.from, ...original.to, ...original.cc] : original.from;
        if (!forward) participants.forEach(p => {
            if (address(p) !== self || participants.length === 1) unique.set(address(p), p);
        });
        const quote = '\n\n---------- 原始邮件 ----------\n发件人：' + fullNames(original.from) +
            '\n时间：' + date(original.date, true) + '\n主题：' + original.subject + '\n\n' + original.body;
        const recipients = Array.from(unique.values());
        let attachments = [];
        if (forward && original.attachments.length) {
            $('mailForward').disabled = true;
            try {
                attachments = await request('messages/' + encodeURIComponent(original.id) + '/forward-attachments', 'POST');
            } catch (e) {
                if (!await confirmAction(e.message + '。仅转发正文？', '仅转发正文')) return;
            } finally {
                $('mailForward').disabled = false;
            }
        }
        await edit({subject: subject.slice(0, 200), body: quote, to: recipients.slice(0, 1),
            cc: recipients.slice(1), attachments});
        if (draft && $('mailBody').value === quote) {
            $('mailBody').setSelectionRange(0, 0);
            changed();
        }
    }

    function setCc(open) {
        inputs.cc.closest('.mail-field').hidden = !open;
        $('mailShowCc').hidden = open;
    }
    function removeButton(label, remove) {
        const button = element('button', 'mail-remove');
        button.setAttribute('aria-label', '移除' + label);
        button.append(icon('x'));
        button.onclick = remove;
        return button;
    }
    function renderTags() {
        for (const [kind, input] of Object.entries(inputs)) {
            input.parentNode.querySelectorAll('.mail-tag').forEach(tag => tag.remove());
            draft[kind].forEach(p => {
                const tag = element('span', 'mail-tag');
                tag.title = p.email;
                tag.append(element('span', '', personName(p)), removeButton(personName(p), () => {
                    draft[kind] = draft[kind].filter(item => item !== p);
                    renderTags();
                    changed();
                }));
                input.before(tag);
            });
            input.placeholder = draft[kind].length ? '' : '姓名或邮箱';
        }
    }
    function add(kind, people, replace = false) {
        const other = otherKind(kind);
        const chosen = new Map((replace ? [] : draft[kind]).map(p => [address(p), p]));
        for (const person of people) chosen.set(address(person), person);
        const remaining = draft[other].filter(p => !chosen.has(address(p)));
        if (chosen.size + remaining.length > maxRecipients) {
            error(limitMessage);
            return false;
        }
        draft[kind] = [...chosen.values()];
        draft[other] = remaining;
        inputs[kind].value = '';
        suggestions.hidden = true;
        renderTags();
        changed();
        return true;
    }
    // 失焦与点击发送通常会连续触发。复用同一份解析请求，避免重复写入或串到下一封草稿。
    function acceptText(kind) {
        const input = inputs[kind], value = input.value.trim(), editing = draft;
        if (!value) return true;
        const pending = resolving[kind];
        if (pending?.editing === editing && pending.value === value) return pending.task;
        const terms = value.split(/[,;，；、\s]+/).filter(Boolean);
        if (terms.length > maxRecipients) {
            error(limitMessage);
            return false;
        }
        const task = request('contacts/resolve', 'POST', terms).then(people => {
            if (signal.aborted || draft !== editing || value !== input.value.trim()) return false;
            return add(kind, people);
        }).catch(() => false).finally(() => {
            if (resolving[kind]?.task === task) delete resolving[kind];
        });
        resolving[kind] = {task, value, editing};
        return task;
    }

    function suggest(kind) {
        const input = inputs[kind], q = input.value.trim(), version = ++suggestionVersion;
        suggestions.hidden = true;
        clearTimeout(suggestionTimer);
        if (!q) return;
        suggestionTimer = setTimeout(async () => {
            try {
                const result = await request('contacts/search', 'POST', {q, page: 0});
                if (version !== suggestionVersion || document.activeElement !== input || q !== input.value.trim()) return;
                matches = result.contacts.slice(0, 8);
                renderSuggestions(kind, input);
            } catch (e) {
                if (version === suggestionVersion && document.activeElement === input) error(e.message);
            }
        }, 160);
    }

    function renderSuggestions(kind, input) {
        highlight = 0;
        suggestions.replaceChildren();
        matches.forEach((p, index) => {
            const option = element('button', '', p.name);
            option.setAttribute('role', 'option');
            option.setAttribute('aria-selected', String(index === 0));
            option.append(element('small', '', p.email));
            option.onmousedown = e => e.preventDefault();
            option.onclick = () => { add(kind, [p]); input.focus(); };
            suggestions.append(option);
        });
        if (!matches.length) suggestions.append(element('p', '', '没有匹配的同事'));
        input.closest('.mail-field').after(suggestions);
        suggestions.hidden = false;
    }
    for (const [kind, input] of Object.entries(inputs)) {
        input.oninput = e => {
            if (e.isComposing) return;
            error();
            $('mailSaveState').textContent = '';
            if (/[,;，；、\s]$/.test(input.value)) {
                suggestions.hidden = true;
                acceptText(kind);
                return;
            }
            suggest(kind);
        };
        input.onblur = () => {
            if (!draft || busy || signal.aborted) return;
            suggestions.hidden = true;
            acceptText(kind);
        };
        input.onkeydown = e => {
            if (e.isComposing) return;
            if (e.key === 'Escape' && !suggestions.hidden) {
                e.stopPropagation();
                suggestions.hidden = true;
            } else if (['ArrowDown', 'ArrowUp'].includes(e.key) && !suggestions.hidden && matches.length) {
                e.preventDefault();
                highlight = (highlight + (e.key === 'ArrowDown' ? 1 : -1) + matches.length) % matches.length;
                Array.from(suggestions.children).forEach((el, i) => el.setAttribute('aria-selected', String(i === highlight)));
                suggestions.children[highlight].scrollIntoView({block: 'nearest'});
            } else if (e.key === 'Enter') {
                e.preventDefault();
                if (!suggestions.hidden && matches.length) add(kind, [matches[highlight]]);
                else Promise.resolve(acceptText(kind)).then(valid => {
                    if (!valid && document.activeElement === input && $('mailEditError').hidden) error('请从通讯录选择同事');
                });
            } else if (e.key === 'Backspace' && !input.value && draft[kind].length) {
                draft[kind].pop();
                renderTags();
                changed();
            }
        };
    }

    async function openPicker(kind) {
        if (!draft || busy || validating) return;
        // 点击选人会先触发输入框失焦。两个栏位都解析完成后，才能快照已选名单。
        validating = true;
        try {
            for (const key of ['to', 'cc']) {
                if (!await acceptText(key) && inputs[key].value.trim()) {
                    if ($('mailEditError').hidden) error('请核对已输入的姓名或邮箱');
                    inputs[key].focus();
                    return;
                }
            }
        } finally { validating = false; }
        if (signal.aborted || !draft || box.classList.contains('minimized')) return;
        picking = kind;
        chosen = new Map(draft[kind].map(p => [address(p), p]));
        $('mailPickTitle').textContent = kind === 'to' ? '选择收件人' : '选择抄送人';
        $('mailContactQuery').value = '';
        picker.showModal();
        loadDirectory();
    }

    async function loadDirectory(append = false) {
        clearTimeout(searchTimer);
        const version = ++directoryVersion;
        const q = $('mailContactQuery').value.trim();
        const page = append ? nextPage : 0;
        if (!append) {
            directoryRows = [];
            nextPage = null;
            renderDirectory();
            $('mailOptions').replaceChildren(element('p', 'mail-empty', '正在加载…'));
        } else {
            $('mailMoreContacts').disabled = true;
        }
        try {
            const result = await request('contacts/search', 'POST', {q, page});
            if (!picker.open || version !== directoryVersion) return;
            directoryRows.push(...result.contacts);
            nextPage = result.more ? page + 1 : null;
            renderDirectory();
        } catch (e) {
            if (!picker.open || version !== directoryVersion) return;
            const retry = element('button', 'mail-text', e.message + '，点击重试');
            retry.onclick = () => loadDirectory(append);
            if (append) $('mailMoreContacts').replaceWith(retry);
            else $('mailOptions').replaceChildren(retry);
            retry.id = 'mailMoreContacts';
        }
    }

    function renderDirectory() {
        $('mailSelectedCount').textContent = chosen.size;
        const other = new Set(draft[otherKind(picking)].map(address));
        const full = new Set([...other, ...chosen.keys()]).size >= maxRecipients;
        $('mailLimit').hidden = !full;
        const options = $('mailOptions'), selected = $('mailChosen');
        const scroll = options.scrollTop;
        options.replaceChildren();
        selected.replaceChildren();
        let department;
        for (const p of directoryRows) {
            if (department !== p.department) {
                department = p.department;
                options.append(element('h3', '', department));
            }
            const row = element('label', 'contact-option');
            const input = element('input');
            input.type = 'checkbox';
            input.checked = chosen.has(address(p));
            input.disabled = full && !input.checked && !other.has(address(p));
            input.onchange = () => {
                if (input.checked) chosen.set(address(p), p);
                else chosen.delete(address(p));
                renderDirectory();
            };
            const info = element('span', '', p.name);
            info.append(element('small', '', p.email));
            row.append(input, info);
            options.append(row);
        }
        if (nextPage != null) {
            const more = element('button', 'mail-text', '加载更多同事');
            more.id = 'mailMoreContacts';
            more.onclick = () => loadDirectory(true);
            options.append(more);
        }
        if (!options.childElementCount) options.append(element('p', 'mail-empty', '没有找到同事'));
        options.scrollTop = scroll;
        chosen.forEach((p, key) => {
            const row = element('span', 'chosen-person', personName(p));
            row.append(removeButton(personName(p), () => { chosen.delete(key); renderDirectory(); }));
            selected.append(row);
        });
    }

    function renderFiles() {
        const files = $('mailUploads');
        files.hidden = !draft.files.length;
        files.replaceChildren();
        draft.files.forEach(file => {
            const item = element('span', 'mail-attachment');
            item.append(icon('clip'), element('span', '', file.name), element('small', '', size(file.size)),
                removeButton(file.name, () => {
                    draft.files = draft.files.filter(f => f !== file);
                    renderFiles();
                    changed();
                }));
            files.append(item);
        });
    }
    async function upload(files) {
        if (busy || draft.uploading || !files.length) return;
        if (draft.files.length + files.length > 5) return error('最多添加 5 个附件');
        if (files.some(f => !f.size || f.size > 5242880)) return error('请选择不超过 5 MB 的非空文件');
        if ([...files, ...draft.files].reduce((sum, f) => sum + f.size, 0) > 20971520) return error('附件合计不能超过 20 MB');
        draft.uploading = true;
        $('mailAttach').disabled = true;
        $('mailSaveState').textContent = '正在上传…';
        clearTimeout(timer);
        try {
            for (const file of files) {
                const data = new FormData();
                data.append('file', file);
                draft.files.push(await request('attachments', 'POST', data));
                draft.revision++;
                draft.requestId = uid();
                renderFiles();
            }
            error();
        } catch (e) {
            error(e.message);
        } finally {
            draft.uploading = false;
            $('mailAttach').disabled = false;
            $('mailSaveState').textContent = '';
            await save().catch(e => error(e.message));
        }
    }

    $('mailSubject').oninput = $('mailBody').oninput = changed;
    $('mailAttach').onclick = () => $('mailFiles').click();
    $('mailFiles').onchange = e => { upload(Array.from(e.target.files)); e.target.value = ''; };
    box.ondragover = e => e.preventDefault();
    box.ondrop = e => {
        if (e.dataTransfer.files.length) { e.preventDefault(); upload(Array.from(e.dataTransfer.files)); }
    };
    $('mailShowCc').onclick = () => { setCc(true); inputs.cc.focus(); };
    $('mailPickTo').onclick = () => openPicker('to');
    $('mailPickCc').onclick = () => openPicker('cc');
    $('mailContactQuery').oninput = () => {
        clearTimeout(searchTimer);
        directoryVersion++;
        $('mailOptions').replaceChildren(element('p', 'mail-empty', '正在查询…'));
        searchTimer = setTimeout(loadDirectory, 180);
    };
    $('mailPickClose').onclick = $('mailPickCancel').onclick = () => picker.close();
    $('mailPickDone').onclick = () => {
        if (add(picking, chosen.values(), true)) picker.close();
    };
    $('mailClose').onclick = $('mailSave').onclick = () => complete('save');
    $('mailDiscard').onclick = () => complete('discard');
    $('mailSend').onclick = () => complete('send');
    document.addEventListener('keydown', event => {
        if (!draft || event.isComposing || busy || document.querySelector('dialog[open]') || box.classList.contains('minimized')) return;
        if (event.key === 'Escape') minimize();
        if (event.key === 'Enter' && (event.metaKey || event.ctrlKey)) {
            event.preventDefault();
            complete('send');
        }
    }, {signal});
    // 浏览器离开站点与站内切换共用判断，已自动保存的邮件不会阻止导航。
    const pending = () => draft && (busy || validating || draft.saving || draft.uploading || pendingText()
        || draft.revision !== draft.saved && !empty());
    beforeLeave(() => {
        if (!pending()) return true;
        restore();
        toast(busy || validating || draft.saving || draft.uploading
            ? '邮件正在处理，请稍后再离开' : '邮件尚未保存，请先存草稿或丢弃');
        return false;
    });
    window.addEventListener('beforeunload', event => {
        if (pending()) {
            event.preventDefault();
            event.returnValue = '';
        }
    }, {signal});
    return {active, edit, respond, isEditing: () => !!draft};
}
