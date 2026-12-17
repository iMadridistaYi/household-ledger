(() => {
    'use strict';
    const form = document.getElementById('coverage-form');
    const dialog = document.getElementById('coverage-choice');
    const boxes = Array.from(form.querySelectorAll('[data-cents]'));
    const submit = form.querySelector('[type=submit]');
    const error = document.getElementById('coverage-error');
    const n = BigInt(form.dataset.months);
    const divide = (x,y) => (2n*x+y)/(2n*y);
    const money = cents => '¥' + (cents/100n).toLocaleString('zh-CN') + '.' + String(cents%100n).padStart(2,'0');
    let saving = false;
    function estimate() {
        const months = form.elements.months;
        const selected = boxes.filter(el => el.checked);
        const sum = selected.reduce((v,el) => v + BigInt(el.dataset.cents), 0n);
        submit.disabled = saving || !selected.length || !months.validity.valid;
        document.getElementById('coverage-avg').textContent = !selected.length ? '请至少选择一项'
            : !n ? '暂无已提交的历史支出' : '月均支出 ' + money(divide(sum,n));
        let value = '';
        if (selected.length && n && !sum) value = '所选项目月均支出为零';
        if (selected.length && n && sum) {
            if (form.dataset.cash) {
                const tenths = divide(BigInt(form.dataset.cash)*n*10n,sum);
                const avg = divide(sum,n);
                if (avg && months.validity.valid) {
                    const target = avg * BigInt(months.value);
                    const left = BigInt(form.dataset.cash) - target;
                    const free = left > 0n ? divide(left*10n,avg) : 0n;
                    value = '全部现金可维持 ' + tenths/10n + '.' + tenths%10n + ' 个月 · 应急储备目标 ' + money(target)
                        + (left<0n ? ' · 尚缺 ' + money(-left) : ' · 可用资金 ' + money(left))
                        + ' · 不动用应急金可维持 ' + free/10n + '.' + free%10n + ' 个月';
                } else value = avg ? '请输入 1 至 120 的整数' : '月均支出不足一分钱';
            } else value = '待核对现金';
        }
        document.getElementById('coverage-result').textContent = value;
    }
    form.addEventListener('input',estimate);
    form.querySelectorAll('[data-reserve]').forEach(button => button.addEventListener('click', () => {
        form.elements.months.value = button.dataset.reserve;
        estimate();
    }));
    document.getElementById('coverage-all').addEventListener('click',() => {
        boxes.forEach(b => b.checked = true);
        estimate();
    });
    dialog.addEventListener('cancel', e => { if (saving) e.preventDefault(); });
    dialog.addEventListener('close',() => {
        form.reset();
        error.textContent = '';
        estimate();
    });
    document.getElementById('coverage-calc').addEventListener('click',e => {
        if (e.target.closest('[data-open-dialog]')) e.currentTarget.close();
    });
    form.addEventListener('submit',async event => {
        event.preventDefault();
        if (saving || submit.disabled) return;
        const body = new URLSearchParams(new FormData(form));
        saving = true;
        error.textContent = '';
        dialog.querySelectorAll('button,input:not([type=hidden])').forEach(el => el.disabled = true);
        try {
            const response = await fetch(form.action,{method:'POST',body,headers:{'X-Requested-With':'XMLHttpRequest'}});
            if (response.status === 204) {
                const url = new URL(location.href);
                url.searchParams.set('month',form.elements.month.value);
                url.hash = 'cash-analysis';
                if (url.pathname + url.search === location.pathname + location.search) {
                    history.replaceState(null,'',url);
                    location.reload();
                } else location.assign(url);
                return;
            }
            error.textContent = response.status === 409 ? '家人已修改设置或项目有变化，请刷新后重新核对。'
                : response.status === 403 || response.redirected ? '登录已失效或没有权限，请刷新后重试。'
                : '保存失败，请核对所选项目后重试。';
        } catch {
            error.textContent = '网络连接中断，请刷新后核对保存结果。';
        }
        saving = false;
        dialog.querySelectorAll('button,input:not([type=hidden])').forEach(el => el.disabled = false);
        estimate();
    });
    estimate();
})();

(() => {
    const goal = document.querySelector('#goal-choice input[name=amount]');
    const total = document.getElementById('goal-total');
    function estimateGoal() {
        total.textContent = '';
        if (!goal.validity.valid || !goal.value || !total.dataset.base) return;
        const cents = value => {
            const [whole, fraction=''] = value.replace('-','').split('.');
            return BigInt(whole + fraction.padEnd(2,'0')) * (value.startsWith('-') ? -1n : 1n);
        };
        const amount = cents(total.dataset.base) + cents(goal.value);
        const abs = amount < 0n ? -amount : amount;
        total.textContent = '目标净资产 ' + (amount < 0n ? '−' : '') + '¥' + (abs/100n).toLocaleString('zh-CN')
            + '.' + String(abs%100n).padStart(2,'0');
    }
    goal.addEventListener('input',estimateGoal);
    for (const form of document.querySelectorAll('.plan-form')) {
        form.closest('dialog').addEventListener('close', () => { form.reset(); estimateGoal(); });
    }
    document.querySelector('#health-choice [data-open-dialog]').addEventListener('click', e => e.target.closest('dialog').close());
    estimateGoal();
})();
