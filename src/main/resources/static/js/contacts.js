FlowPage.register('contacts', () => {
    const scope = document.getElementById('visibility');
    const hint = document.getElementById('contactVisibility');
    function update() {
        hint.hidden = !scope.value || scope.value === 'PRIVATE';
        hint.textContent = hint.hidden ? '' : scope.selectedOptions[0].text + '成员可查看联系方式和业务备注。';
    }
    scope.addEventListener('change', update);
    update();
});
