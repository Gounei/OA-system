FlowPage.register('contacts', () => {
    const scope = document.getElementById('visibility');
    const hint = document.getElementById('contactVisibility');
    function update() {
        hint.hidden = !scope.value || scope.value === 'PRIVATE';
        hint.textContent = hint.hidden ? '' : scope.selectedOptions[0].text + '成员可查看联系方式和业务备注。';
    }
    scope.addEventListener('change', update);
    update();

    const {phone, email} = scope.form.elements;
    function validateContact() {
        const number = phone.value.trim(), address = email.value.trim();
        phone.setCustomValidity(!number && !address ? '电话和邮箱至少填写一项'
            : number && !/^(?=(?:\D*\d){3})[+\d ()#-]+$/.test(number) ? '请输入有效电话号码' : '');
        email.setCustomValidity(address && !/^[\p{L}\d._+%-]+@[\p{L}\d.-]+\.[\p{L}]{2,}$/u.test(address)
            ? '请输入有效邮箱地址' : '');
        phone.dispatchEvent(new Event('validitychange', {bubbles: true}));
    }
    for (const input of [phone, email]) input.addEventListener('input', validateContact);
    validateContact();
});
