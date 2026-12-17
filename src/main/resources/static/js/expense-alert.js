(() => {
    'use strict';
    const dialog = document.getElementById('expense-compare');
    const form = document.getElementById('alert-rule');
    const {enabled,amount,rate} = form.elements;
    const results = document.getElementById('compare-results');
    const footer = results.nextElementSibling;
    const close = document.getElementById('compare-close');
    const edit = document.getElementById('edit-alert');
    const title = document.getElementById('compare-title');
    const originalTitle = title.textContent;
    const preview = document.getElementById('alert-preview');
    const submit = form.querySelector('[type=submit]');
    const error = document.getElementById('alert-error');
    let saving = false;

    // Missing history: examples live only inside the editor, never in a form field.
    if (preview.dataset.example === 'true') {
        for (const [name,sum,now] of [['家庭餐饮',660000,300000],['通勤交通',180000,105000],['家庭房租',900000,350000]]) {
            const row = document.createElement('div');
            row.className = 'alert-sample';
            row.dataset.now = now;
            row.dataset.sum = sum;
            row.innerHTML = '<div><b></b><small></small></div><div><span></span><small></small></div>';
            row.querySelector('b').textContent = name;
            preview.append(row);
        }
    }
    const rows = [...preview.querySelectorAll('.alert-sample')];
    const money = cents => '¥' + (cents/100n).toLocaleString('zh-CN') + '.' + String(cents%100n).padStart(2,'0');
    function units(input) {
        const text = input.value.trim();
        if (!/^[0-9]{1,16}([.][0-9]{1,2})?$/.test(text)) return 0n;
        const [whole,part=''] = text.split('.');
        return BigInt(whole + part.padEnd(2,'0'));
    }
    function estimate() {
        const on = enabled.checked;
        const min = units(amount), pct = units(rate);
        const invalid = on && (!min || !pct);
        form.querySelector('.alert-toggle span').textContent = on ? '已开启' : '已关闭';
        document.getElementById('alert-intro').textContent = on
            ? '同一项支出和前三个月的平均金额相比，两个条件都满足才提醒。'
            : '关闭后不再提醒。重新开启时保留上次保存的金额和涨幅。';
        form.querySelector('.alert-fields').hidden = !on;
        document.getElementById('alert-invalid').hidden = !invalid;
        amount.setAttribute('aria-invalid',String(on && !min));
        rate.setAttribute('aria-invalid',String(on && !pct));
        submit.disabled = invalid || saving;
        preview.hidden = invalid || !on;
        if (preview.hidden) return;
        let count = 0;
        for (const row of rows) {
            const sum = BigInt(row.dataset.sum), now = BigInt(row.dataset.now);
            const delta = 3n*now - sum;
            const enough = delta >= 3n*min;
            const rising = delta*10000n >= sum*pct;
            const hit = enough && rising;
            if (hit) count++;
            const [label,detail] = row.children;
            label.lastElementChild.textContent = '月均 ' + money((sum+1n)/3n) + ' → 本月 ' + money(now);
            const badge = detail.firstElementChild;
            badge.className = hit ? 'extra' : 'quiet';
            badge.textContent = hit ? '提醒' : delta<=0n ? '未增加' : !enough && !rising ? '均未达标'
                : !enough ? '多花金额不足' : '涨幅不足';
            const tenths = (delta*1000n + sum/2n)/sum;
            detail.lastElementChild.textContent = delta<=0n ? '' :
                '多 ' + money((delta+1n)/3n) + ' · +' + (tenths/10n) + '.' + (tenths%10n) + '%';
        }
        document.getElementById('alert-count').textContent = rows.length ? '提醒 ' + count + ' 项' : '';
    }
    function setEditor(open) {
        form.reset();
        error.hidden = true;
        form.hidden = !open;
        results.hidden = footer.hidden = open;
        title.textContent = open ? '支出提醒规则' : originalTitle;
        if (open) {
            estimate();
            form.querySelector('.management-dialog-body').scrollTop = 0;
            enabled.focus({preventScroll:true});
        } else if (dialog.open) edit.focus({preventScroll:true});
    }
    edit.onclick = () => setEditor(true);
    close.onclick = () => form.hidden ? dialog.close() : setEditor(false);
    document.getElementById('alert-cancel').onclick = () => setEditor(false);
    dialog.addEventListener('cancel', e => {
        if (form.hidden) return;
        e.preventDefault();
        if (!saving) setEditor(false);
    });
    dialog.addEventListener('close', () => setEditor(false));
    form.addEventListener('input',estimate);
    document.getElementById('alert-default').onclick = () => {
        enabled.checked = true;
        amount.value = form.dataset.defaultAmount;
        rate.value = form.dataset.defaultRate;
        estimate();
    };
    function reloadComparison() {
        const url = new URL(location.href);
        url.searchParams.set('month',form.elements.month.value);
        url.hash = 'expense-compare';
        history.replaceState(null,'',url);
        location.reload();
    }
    document.getElementById('alert-reload').onclick = reloadComparison;
    if (location.hash === '#expense-compare') {
        history.replaceState(null,'',location.pathname+location.search);
        const opener = document.querySelector('[data-open-dialog="expense-compare"]');
        opener.focus({preventScroll:true});
        opener.scrollIntoView({block:'nearest'});
        dialog.showModal();
        edit.focus({preventScroll:true});
    }
    form.addEventListener('submit',async e => {
        e.preventDefault();
        if (saving || submit.disabled) return;
        const body = new URLSearchParams(new FormData(form));
        body.set('enabled',String(enabled.checked));
        body.set('amount',amount.value.trim());
        body.set('rate',rate.value.trim());
        error.hidden = true;
        saving = true;
        const controls = [close,...form.querySelectorAll('button,input:not([type=hidden])')];
        controls.forEach(c => c.disabled = true);
        try {
            const response = await fetch(form.action,{method:'POST',body,headers:{'X-Requested-With':'XMLHttpRequest'}});
            if (response.status === 204) return reloadComparison();
            error.firstElementChild.textContent = response.status === 409 ? '家人已修改规则，请重新加载后核对。'
                : response.status === 403 || response.redirected ? '登录已失效或没有权限。'
                : '保存失败，请检查金额和涨幅后重试。';
        } catch {
            error.firstElementChild.textContent = '网络中断，请重新加载核对保存结果。';
        }
        saving = false;
        controls.forEach(c => c.disabled = false);
        error.hidden = false;
        estimate();
    });
})();
