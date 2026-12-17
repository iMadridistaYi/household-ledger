(() => {
    const root = document.documentElement;
    const key = 'household-ledger.skin';
    let skin = 'ice';
    try { if (localStorage.getItem(key) === 'night') skin = 'night'; } catch {}
    root.dataset.skin = skin;
    document.addEventListener('DOMContentLoaded', () => {
        const toggle = document.querySelector('#themeSwitch');
        if (toggle) {
            toggle.setAttribute('aria-pressed', String(skin === 'night'));
            toggle.addEventListener('click', () => {
                skin = skin === 'ice' ? 'night' : 'ice';
                root.dataset.skin = skin;
                toggle.setAttribute('aria-pressed', String(skin === 'night'));
                try { localStorage.setItem(key, skin); } catch {}
                window.dispatchEvent(new Event('ledger-theme'));
            });
        }
        const picker = document.querySelector('.month-picker');
        if (!picker) return;
        const month = picker.querySelector('input[type=month]');
        month.setAttribute('aria-label', '账本月份');
        month.addEventListener('change', () => {
            if (month.checkValidity()) picker.requestSubmit();
        });
        picker.querySelectorAll('[data-step]').forEach(button => {
            button.addEventListener('click', () => {
                month.stepUp(Number(button.dataset.step));
                picker.requestSubmit();
            });
        });
    });
})();
