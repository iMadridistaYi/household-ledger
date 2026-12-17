(() => {
    'use strict';
    document.addEventListener('click', event => {
        const opener = event.target.closest('[data-open-dialog]');
        if (opener) document.getElementById(opener.dataset.openDialog)?.showModal();
        if (event.target.closest('[data-close-dialog]')) event.target.closest('dialog')?.close();
    });
    document.querySelector('dialog[data-show-dialog]')?.showModal();
    window.ledgerFormPage = async form => {
        const response = await fetch(form.action, {
            method: 'POST', body: new URLSearchParams(new FormData(form))
        });
        if ([401, 403].includes(response.status) || new URL(response.url).pathname.endsWith('/login')) {
            throw Error('登录已失效，请重新登录。');
        }
        if (!response.ok) throw Error('保存失败，请核对表单后重试。');
        const page = new DOMParser().parseFromString(await response.text(), 'text/html');
        const problem = page.querySelector('.workspace > .notice.problem');
        if (problem) throw Error(problem.textContent);
        return page;
    };
})();
