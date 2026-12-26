FlowPage.register('invitation', () => {
    const letter = document.getElementById('letter');
    const people = document.getElementById('recipient');
    const draft = document.getElementById('emailDraft');
    const copy = document.getElementById('copyLetter');
    function refresh() {
        const address = people?.selectedOptions[0]?.dataset.address;
        draft.hidden = !address;
        if (!address) {
            draft.removeAttribute('href');
            return;
        }
        const subject = '会议邀请：' + letter.dataset.subject.replace(/[\r\n]/g, ' ');
        draft.href = 'mailto:' + encodeURIComponent(address).replace('%40', '@') +
            '?subject=' + encodeURIComponent(subject) + '&body=' + encodeURIComponent(letter.value);
    }
    copy.addEventListener('click', async () => {
        try {
            await navigator.clipboard.writeText(letter.value);
            FlowUI.notify('已复制会议邀请');
        } catch {
            letter.select();
            FlowUI.notify('已选中邀请正文，请手动复制');
        }
    });
    people?.addEventListener('change', refresh);
    letter.addEventListener('input', refresh);
    refresh();
});
