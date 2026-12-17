(() => {
    'use strict';
    const panel = document.getElementById('inv-calculator');
    if (!panel) return;

    const formula = document.getElementById('inv-calc-formula');
    const reading = document.getElementById('inv-calc-result');
    const apply = document.getElementById('inv-calc-apply');
    const previous = document.getElementById('inv-calc-previous');
    let active;
    let result;

    function calculate(source) {
        if (source.length > formula.maxLength) throw Error('算式太长');
        const normalized = source.replace(/[×÷−（）。]/g, symbol => ({
            '×': '*', '÷': '/', '−': '-', '（': '(', '）': ')', '。': '.'
        })[symbol]);
        const tokens = normalized.match(/\d+\.?\d*|\.\d+|\S/g) || [];
        let cursor = 0;

        function atom() {
            const token = tokens[cursor++];
            if (token === '+' || token === '-') {
                const [n, d] = atom();
                return [token === '-' ? -n : n, d];
            }
            if (token === '(') {
                const value = sum();
                if (tokens[cursor++] !== ')') throw Error('请补上右括号');
                return value;
            }
            if (!token || !/^(?:\d+\.?\d*|\.\d+)$/.test(token)) throw Error('请检查数字和运算符');
            const [whole, decimal = ''] = token.split('.');
            return [BigInt(whole + decimal), 10n ** BigInt(decimal.length)];
        }
        function product() {
            let [n, d] = atom();
            while (tokens[cursor] === '*' || tokens[cursor] === '/') {
                const operator = tokens[cursor++];
                const [right, divisor] = atom();
                if (operator === '*') {
                    n *= right;
                    d *= divisor;
                } else {
                    if (right === 0n) throw Error('除数不能为零');
                    n *= right < 0n ? -divisor : divisor;
                    d *= right < 0n ? -right : right;
                }
            }
            return [n, d];
        }
        function sum() {
            let [n, d] = product();
            while (tokens[cursor] === '+' || tokens[cursor] === '-') {
                const operator = tokens[cursor++];
                const [right, divisor] = product();
                n = n * divisor + (operator === '+' ? right : -right) * d;
                d *= divisor;
            }
            return [n, d];
        }
        const [numerator, denominator] = sum();
        if (cursor !== tokens.length) throw Error('请检查运算符或括号');
        if (numerator < 0n) throw Error('余额不能为负数');
        // Round the exact result once, to cents, before checking DECIMAL(18,2).
        const cents = (numerator * 200n + denominator) / (2n * denominator);
        if (cents >= 10n ** 18n) throw Error('金额超出可填写范围');
        const fraction = String(cents % 100n).padStart(2, '0');
        const whole = cents / 100n;
        return { value: whole + '.' + fraction, display: '¥' + whole.toLocaleString('zh-CN') + '.' + fraction };
    }

    function update() {
        result = null;
        reading.classList.remove('invalid');
        reading.textContent = '¥—';
        if (formula.value.trim()) {
            try {
                result = calculate(formula.value);
                reading.textContent = result.display;
            } catch (error) {
                reading.textContent = error.message;
                reading.classList.add('invalid');
            }
        }
        apply.disabled = result === null;
    }

    function position() {
        if (!panel.open || !active) return;
        const anchor = active.field.getBoundingClientRect();
        const box = panel.getBoundingClientRect();
        const below = anchor.bottom + 8;
        const above = anchor.top - box.height - 8;
        let left = Math.max(12, Math.min(anchor.right - box.width, innerWidth - box.width - 12));
        let top = below + box.height <= innerHeight - 10 ? below : above;
        if (top < 10) {
            const aside = anchor.left - box.width - 12;
            if (aside >= 12) left = aside;
            else if (anchor.right + box.width + 24 <= innerWidth) left = anchor.right + 12;
            top = Math.max(10, Math.min(anchor.top - 48, innerHeight - box.height - 10));
        }
        panel.style.left = left + 'px';
        panel.style.top = top + 'px';
    }

    document.querySelectorAll('.inv-calc-trigger').forEach(trigger => {
        trigger.addEventListener('click', () => {
            const field = trigger.parentElement.querySelector('input');
            if (!field || field.disabled || panel.open) return;
            active = { field, trigger };
            trigger.setAttribute('aria-expanded', 'true');
            document.getElementById('inv-calc-account').textContent = trigger.dataset.account;
            previous.hidden = !trigger.dataset.previous;
            formula.value = field.value;
            update();
            panel.showModal();
            position();
            formula.setSelectionRange(formula.value.length, formula.value.length);
        });
    });
    panel.addEventListener('close', () => {
        if (!active) return;
        active.trigger.setAttribute('aria-expanded', 'false');
        active.field.focus({ preventScroll: true });
        active = null;
    });
    panel.addEventListener('click', event => {
        if (event.target !== panel) return;
        const box = panel.getBoundingClientRect();
        if (event.clientX < box.left || event.clientX > box.right
                || event.clientY < box.top || event.clientY > box.bottom) panel.close();
    });
    panel.querySelectorAll('[data-calc-close]').forEach(button => {
        button.addEventListener('click', () => panel.close());
    });

    previous.addEventListener('click', () => {
        formula.value = active.trigger.dataset.previous;
        formula.focus({ preventScroll: true });
        formula.setSelectionRange(formula.value.length, formula.value.length);
        update();
    });
    panel.querySelectorAll('[data-key]').forEach(button => {
        button.addEventListener('mousedown', event => event.preventDefault());
        button.addEventListener('click', () => {
            const key = button.dataset.key;
            const start = formula.selectionStart;
            const end = formula.selectionEnd;
            if (key === '清空') formula.value = '';
            else if (key === '⌫') formula.setRangeText('', start === end ? Math.max(0, start - 1) : start, end, 'end');
            else if (key !== '=' && formula.value.length - (end - start) < formula.maxLength) {
                formula.setRangeText(key, start, end, 'end');
            }
            update();
        });
    });
    formula.addEventListener('input', update);
    formula.addEventListener('keydown', event => {
        if (event.key !== 'Enter') return;
        event.preventDefault();
        if (result) apply.click();
    });
    apply.addEventListener('click', () => {
        if (!result || !active || active.field.disabled) return;
        const { field } = active;
        field.value = result.value;
        field.dispatchEvent(new Event('input', { bubbles: true }));
        panel.close();
        field.focus({ preventScroll: true });
    });
    window.addEventListener('resize', position);
    window.addEventListener('scroll', position, { passive: true });
})();
