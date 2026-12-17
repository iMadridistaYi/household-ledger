(() => {
    'use strict';
    const root = document.querySelector('.managed-page');
    if (!root) return;
    const list = document.getElementById('management-list');
    const search = document.getElementById('mg-account-search');
    let saving = false;
    root.addEventListener('cancel', event => { if (saving) event.preventDefault(); }, true);
    root.addEventListener('submit', async event => {
        const form = event.target.closest('[data-managed-form]');
        if (!form) return;
        event.preventDefault();
        if (saving) return;
        const dialog = form.closest('dialog');
        const problem = form.querySelector('.notice.problem');
        const confirmation = form.querySelector('.mg-form-confirmation');
        const keepOpen = event.submitter?.hasAttribute('data-continue');
        const buttons = [...dialog.querySelectorAll('button')];
        problem.hidden = true;
        if (confirmation) confirmation.hidden = true;
        saving = true;
        buttons.forEach(button => button.disabled = true);
        try {
            const page = await window.ledgerFormPage(form);
            const updated = page.getElementById('management-list');
            if (!updated) throw Error('无法读取最新列表，请刷新后核对。');
            if (!keepOpen) dialog.close();
            const openerId = dialog.id;
            list.replaceChildren(...updated.childNodes);
            root.dispatchEvent(new CustomEvent('ledger-management-updated', {detail: openerId}));
            const revision = page.querySelector('#account-settings [name=revision]')?.value;
            if (keepOpen) form.reset();
            if (revision) root.querySelectorAll('[name=revision]').forEach(el => el.value = revision);
            document.dispatchEvent(new Event('ledger-account-fields'));
            document.getElementById('management-message').textContent = form.dataset.success || '已保存';
            const subtitle = root.querySelector(':scope > .section-head p');
            const updatedSubtitle = page.getElementById(root.id)?.querySelector(':scope > .section-head p');
            if (subtitle && updatedSubtitle) subtitle.textContent = updatedSubtitle.textContent;
            if (keepOpen) {
                confirmation.textContent = '已保存，可以继续添加。';
                confirmation.hidden = false;
                form.querySelector('input:not([type=hidden])')?.focus({preventScroll:true});
            } else {
                const openers = [...root.querySelectorAll('[data-open-dialog]')];
                const opener = openers.find(button => button.dataset.openDialog === openerId && button.getClientRects().length)
                    || root.querySelector('[data-account-editor="' + CSS.escape(openerId) + '"]');
                (opener || search)?.focus({preventScroll:true});
            }
        } catch (error) {
            problem.textContent = error instanceof TypeError ? '网络异常，请核对保存结果后再试。' : error.message;
            problem.hidden = false;
        } finally {
            saving = false;
            buttons.forEach(button => button.disabled = false);
        }
    });
})();
