(() => {
    'use strict';
    const $ = id => document.getElementById(id);
    const ledger = $('expLedger'), dialog = $('expDialog'), manager = $('expManager');
    const loanForm = $('expLoanDialog')?.querySelector('form'), undoForm = $('expLoanUndo')?.querySelector('form');
    let batch = $('expBatch'), rows = [...ledger.querySelectorAll('tbody tr')];
    const money = n => '¥' + Number(n).toLocaleString('zh-CN', {minimumFractionDigits:2,maximumFractionDigits:2});
    const input = row => row.querySelector('.cost');
    const dirty = row => input(row) && (input(row).validity.badInput || input(row).value !== input(row).defaultValue);
    const pending = row => row.dataset.status === 'PENDING' || dirty(row);
    const message = text => $('expMessage').textContent = text;
    $('expenses').addEventListener('submit', event => {
        const confirmZero = event.target.elements.namedItem('confirmZero');
        if (!confirmZero) return;
        confirmZero.value = 'false';
        if (/[1-9]/.test($('expTotal').textContent)) return;
        if (window.confirm('本月已确认支出为 0 元，确认按零支出提交吗？取消可返回补录。')) {
            confirmZero.value = 'true';
        } else event.preventDefault();
    });
    let busy = false, trend, pie;
    function showConfirmation(row, waiting, valid, skipped) {
        const record = row.querySelector('.bill-record');
        const status = record.querySelector('.bill-status');
        status.querySelector('span').textContent = waiting ? (valid ? '待确认' : '待填写') : skipped ? '未发生' : '已确认';
        status.classList.toggle('done', !waiting && !skipped);
        status.classList.toggle('skipped', !waiting && skipped);
        record.querySelector('.bill-confirmer').textContent = waiting ? '' : record.dataset.confirmer || '';
        record.querySelector('.bill-time').textContent = waiting ? '' : record.dataset.confirmedAt || '确认人和时间未记录';
    }
    function refresh() {
        let blank = 0, filled = 0, cents = 0;
        for (const row of rows) {
            const field = input(row), save = row.querySelector('[data-act=save]');
            const waiting = pending(row), skipped = row.dataset.status === 'SKIPPED';
            const valid = field && field.value !== '' && field.validity.valid;
            if (waiting) {
                if (valid) { cents += Math.round(field.valueAsNumber * 100); filled++; }
                else blank++;
            }
            showConfirmation(row, waiting, valid, skipped);
            row.classList.toggle('is-done', !waiting);
            if (!field) continue;
            save.hidden = !waiting && row.dataset.undo !== 'true';
            save.textContent = waiting ? '确认' : skipped ? '恢复待办' : '撤销确认';
            row.querySelector('[data-act=skip]').hidden = skipped && !waiting;
        }
        $('expPending').textContent = money(cents / 100);
        $('expCount').textContent = filled + ' 项已填金额';
        $('expBlank').textContent = blank + ' 项';
        if (!batch) return;
        const locate=$('expLocate');
        locate.hidden=!(blank+filled);
        locate.textContent=(blank+filled)+' 项支出待处理 · 定位';
        locate.onclick=()=>{
            const field=input(rows.find(pending));
            if(field) focus(field);
        };
        batch.disabled = busy || !filled;
        $('expPublish').disabled = busy || !!(blank + filled);
    }
    function focus(field) {
        field.focus({preventScroll:true});
        field.select();
        field.scrollIntoView({block:'nearest'});
    }
    ledger.addEventListener('input', event => {
        if (event.target.matches('.cost')) { message(''); refresh(); }
    });
    ledger.addEventListener('keydown', event => {
        if (!event.target.matches('.cost') || event.key !== 'Enter' || event.isComposing) return;
        event.preventDefault();
        if (!event.target.reportValidity()) return;
        const costs = [...ledger.querySelectorAll('.cost')];
        const next = costs[costs.indexOf(event.target) + 1];
        if (next) focus(next);
        else batch.focus();
    });
    async function save(list, action = 'save') {
        if (busy) return;
        const changes = [];
        for (const row of list) {
            const field = input(row), skip = action === 'skip', undo = !skip && !pending(row);
            if (!skip && !undo) {
                if (!field.reportValidity()) return;
                if (!field.value) {
                    if (list.length === 1) { focus(field); message('请填写金额，或选择本期未发生。'); }
                    continue;
                }
            }
            changes.push({templateId:row.dataset.template, skip, undo, amount:skip || undo ? null : field.value});
        }
        if (!changes.length) return;
        busy = true;
        ledger.querySelectorAll('button,input.cost').forEach(el => el.disabled = true);
        message('正在保存…');
        try {
            const url = new URL(ledger.dataset.url, location.href);
            url.search = new URLSearchParams({month:ledger.dataset.month, revision:ledger.dataset.revision});
            const response = await fetch(url, {method:'POST', headers:{'Content-Type':'application/json',
                'X-CSRF-TOKEN':ledger.querySelector('[name=_csrf]').value}, body:JSON.stringify(changes)});
            if (response.redirected || [401,403].includes(response.status)) throw Error('会话已失效，请重新登录。');
            if (response.status === 409) throw Error('本月账单已变更，请保留输入后刷新核对。');
            if (!response.ok) throw Error('保存失败，请检查金额和账单状态。');
            const data = await response.json();
            ledger.dataset.revision = data.revision;
            document.querySelectorAll('#expenses [name=revision]').forEach(el => el.value = data.revision);
            for (const change of changes) {
                const row = rows.find(r => r.dataset.template === change.templateId);
                row.dataset.status = change.undo ? 'PENDING' : change.skip ? 'SKIPPED' : 'CONFIRMED';
                const record = row.querySelector('.bill-record');
                record.dataset.confirmer = change.undo ? '' : data.confirmer;
                record.dataset.confirmedAt = change.undo ? '' : data.confirmedAt;
                if (change.skip) input(row).value = '';
                input(row).defaultValue = input(row).value;
                row.dataset.amount = input(row).value;
            }
            $('expTotal').textContent = money(data.total);
            message(data.remaining ? '已保存，剩余 ' + data.remaining + ' 项待处理。' : '已保存，可以确认整月支出。');
            draw();
        } catch (error) {
            message(error instanceof TypeError ? '网络异常，已保留输入，请核对后重试。' : error.message);
            const row=list.find(r=>r.dataset.template===changes[0].templateId);
            if(row && input(row)) requestAnimationFrame(()=>focus(input(row)));
        }
        finally {
            busy = false;
            ledger.querySelectorAll('button,input.cost').forEach(el => el.disabled = false);
            refresh();
        }
    }
    ledger.addEventListener('click', event => {
        if (event.target.closest('#expBatch')) return save(rows.filter(pending));
        if (event.target.closest('#expOnce')) return edit({mode:'ONCE'});
        if (event.target.closest('#expLoanOpen')) {
            if (busy) return;
            loanForm.reset();
            loanForm.querySelector('.notice.problem').hidden = true;
            loanEffect();
            $('expLoanDialog').showModal();
            return;
        }
        const button = event.target.closest('[data-act]');
        if (!button) return;
        const row = button.closest('tr');
        if (button.dataset.act === 'loan-revoke') {
            if (busy) return;
            undoForm.elements.paymentId.value = button.dataset.paymentId;
            undoForm.querySelector('.notice.problem').hidden = true;
            $('expLoanUndoEffect').textContent = row.dataset.name + '将从本期支出移除，借款余额恢复 '
                + money(button.dataset.principal) + '。还款明细保留撤销记录。';
            $('expLoanUndo').showModal();
        } else if (button.dataset.act === 'edit') edit(row.dataset);
        else save([row], button.dataset.act);
    });

    const form = dialog?.querySelector('form'), fields = form?.elements, templateUrl = form?.action;
    function updateMode() {
        const mode = fields.entryMode.value, once = mode === 'ONCE', variable = mode === 'VARIABLE';
        form.action = once ? form.dataset.once : templateUrl;
        const hide = (el, hidden) => { el.disabled = hidden; el.parentElement.hidden = hidden; };
        hide(fields.amount, variable);
        hide(fields.cycle, once || variable);
        fields.cycle.disabled = once;
        if (variable) fields.cycle.value = 'MONTHLY';
        hide(fields.custom, once || fields.cycle.value !== 'CUSTOM');
        fields.custom.required = !fields.custom.disabled;
        hide(fields.enabled, once || !fields.id.value);
        fields.enabled.disabled = once;
        $('expHint').textContent = once ? '仅记入本月，保存后计入支出。' :
            variable ? '每月生成空白账单，月底集中填写实际金额。' : '按周期预填，核对时可以单独更正本月金额。';
    }
    const templateButtons = () => [...manager.querySelectorAll('[data-act=template]')].filter(el => !el.parentElement.hidden);
    function edit(data = {}) {
        if (busy) return;
        const once = data.mode === 'ONCE';
        $('expTitle').textContent = once ? (data.id ? '修改临时支出' : '新增临时支出') : data.id ? '编辑预设' : '新增支出项目';
        for (const name of ['id','name','amount','category','custom']) fields.namedItem(name).value = data[name] ?? '';
        fields.entryMode.value = data.mode || 'FIXED';
        fields.cycle.value = data.cycle || 'MONTHLY';
        fields.enabled.checked = data.enabled !== 'false';
        for (const radio of fields.entryMode) {
            radio.disabled = (radio.value === 'ONCE') !== once;
        }
        const presets = templateButtons();
        $('expSaveNext').hidden = once || !data.id || !presets[presets.findIndex(el => el.dataset.id === data.id) + 1];
        form.querySelector('.notice.problem').hidden = true;
        updateMode();
        if (!dialog.open) dialog.showModal();
        fields.namedItem('name').focus({preventScroll:true});
    }
    form?.addEventListener('change', updateMode);
    $('expClose')?.addEventListener('click', () => dialog.close());
    $('expNew')?.addEventListener('click', () => edit());
    const filter = () => {
        const needle = $('expPresetSearch').value.trim().toLowerCase();
        let count = 0;
        manager.querySelectorAll('[data-act=template]').forEach(button => {
            const shown = button.dataset.name.toLowerCase().includes(needle);
            button.parentElement.hidden = !shown;
            if (shown) count++;
        });
        $('expNoPresets').hidden = count > 0;
    };
    function showCategories(show) {
        $('expPresets').hidden = show;
        $('expCategoryPanel').hidden = !show;
        $('expManagerBody').scrollTop = 0;
        (show ? $('expBackPresets') : $('expPresetSearch')).focus({preventScroll:true});
    }
    $('expManage')?.addEventListener('click', () => {
        if (busy) return;
        manager.showModal();
        showCategories(false);
    });
    $('expTypes')?.addEventListener('click', () => showCategories(true));
    $('expBackPresets')?.addEventListener('click', () => showCategories(false));
    $('expPresetSearch')?.addEventListener('input', filter);
    manager?.addEventListener('click', event => {
        const button = event.target.closest('[data-act=template]');
        if (button) edit(button.dataset);
    });

    function applyPage(page) {
        const fresh = page.querySelector('#expLedger');
        if (!fresh) throw Error('无法读取最新账单，请刷新页面核对。');
        const drafts = new Map(rows.filter(dirty).map(row => [row.dataset.template, input(row).value]));
        ledger.replaceChildren(...fresh.childNodes);
        ledger.dataset.revision = fresh.dataset.revision;
        rows = [...ledger.querySelectorAll('tbody tr')];
        rows.forEach(row => {
            if (input(row) && drafts.has(row.dataset.template)) input(row).value = drafts.get(row.dataset.template);
        });
        batch = $('expBatch');
        $('expTotal').textContent = page.querySelector('#expTotal').textContent;
        history = [...page.querySelectorAll('#expHistory i[data-total]')].map(el => el.dataset);
        const managerScroll = $('expManagerBody').scrollTop;
        for (const id of ['expTemplateList','expCategoryList']) {
            $(id).replaceChildren(...page.getElementById(id).childNodes);
        }
        fields.category.replaceChildren(...page.querySelector('#expDialog [name=category]').childNodes);
        loanForm.elements.accountId.replaceChildren(...page.querySelector('#expLoanDialog [name=accountId]').childNodes);
        document.querySelectorAll('#expenses [name=revision]').forEach(el => el.value = fresh.dataset.revision);
        filter();
        $('expManagerBody').scrollTop = managerScroll;
        updateProjectOptions();
    }
    async function saveSettings(event) {
        event.preventDefault();
        if (busy) return;
        const source = event.currentTarget;
        const overlay = source.closest('dialog');
        const problem = source.querySelector('.notice.problem');
        problem.hidden = true;
        if (rows.some(row => input(row)?.validity.badInput)) {
            problem.textContent = '清单里有未填完的金额，请先核对该输入。';
            problem.hidden = false;
            return;
        }
        const id = fields.id.value;
        const presets = templateButtons();
        const nextId = event.submitter === $('expSaveNext')
            ? presets[presets.findIndex(el => el.dataset.id === id) + 1]?.dataset.id : null;
        busy = true;
        source.querySelectorAll('button').forEach(button => button.disabled = true);
        try {
            const page = await window.ledgerFormPage(source);
            applyPage(page);
            if (manager.open) $('expManagerMessage').textContent = '已保存';
            else message(source === loanForm ? '还款已登记，借款余额已同步更新。'
                : source === undoForm ? '还款已撤销，借款余额已恢复。' : '已保存');
            const next = nextId && templateButtons().find(el => el.dataset.id === nextId);
            const edited = id && templateButtons().find(el => el.dataset.id === id);
            if (edited) {
                const row = edited.closest('.exp-preset-row');
                row.classList.add('exp-preset-saved');
                setTimeout(() => row.classList.remove('exp-preset-saved'), 2200);
            }
            busy = false;
            if (next) edit(next.dataset);
            else {
                overlay.close();
                if (manager.open) (edited || $('expNew')).focus({preventScroll:true});
                else if (source === loanForm || source === undoForm) $('expLoanOpen').focus({preventScroll:true});
            }
            if (source !== form) source.reset();
        } catch (error) {
            problem.textContent = error instanceof TypeError ? '网络异常，请核对保存结果后再试。' : error.message;
            problem.hidden = false;
        } finally {
            busy = false;
            source.querySelectorAll('button').forEach(button => button.disabled = false);
            refresh();
            draw();
        }
    }
    form?.addEventListener('submit', saveSettings);
    $('expCategoryDialog')?.querySelector('form').addEventListener('submit', saveSettings);
    loanForm?.addEventListener('submit', saveSettings);
    undoForm?.addEventListener('submit', saveSettings);
    function loanEffect() {
        const {accountId,amount,interest} = loanForm.elements;
        const selected = accountId.selectedOptions[0];
        const effect = $('expLoanEffect');
        const value = field => {
            const [whole, fraction = ''] = field.split('.');
            return BigInt(whole || 0) * 100n + BigInt(fraction.padEnd(2,'0'));
        };
        const display = number => '¥' + (number / 100n).toLocaleString('zh-CN') + '.' + String(number % 100n).padStart(2,'0');
        if (accountId.options.length === 1) effect.textContent = '暂无可还款的借款。请先在账户管理登记尚欠本金。';
        else if (!selected?.dataset.remaining || !amount.value) effect.textContent = '请选择借款并填写实际支付金额。';
        else if (![amount.value, interest.value].every(entry => /^(?:\d+(?:\.\d{0,2})?|\.\d{1,2})?$/.test(entry))) {
            effect.textContent = '请填写最多两位小数的非负金额。';
        } else {
            const paid = value(amount.value), fee = value(interest.value), balance = value(selected.dataset.remaining);
            const principal = paid - fee;
            if (principal < 0n) effect.textContent = '利息不能超过实付金额。';
            else if (principal > balance) effect.textContent = '归还本金不能超过剩余欠款。';
            else effect.textContent = '本月支出增加 ' + display(paid) + '，其中本金 ' + display(principal) + '、利息 ' + display(fee)
                + '。剩余欠款 ' + display(balance) + ' → ' + display(balance - principal) + '。';
        }
    }
    loanForm?.addEventListener('input', loanEffect);
    for (const panel of [dialog, manager, $('expCategoryDialog'), $('expLoanDialog'), $('expLoanUndo')]) {
        panel?.addEventListener('cancel', event => { if (busy) event.preventDefault(); });
    }
    window.addEventListener('beforeunload', event => {
        if (busy || rows.some(dirty)) { event.preventDefault(); event.returnValue = ''; }
    });

    const project = $('expProject'), range = $('expRange');
    let history = [...document.querySelectorAll('#expHistory i[data-total]')].map(i => i.dataset);
    function updateProjectOptions() {
        const selected = project.value;
        const names = new Set([...history, ...rows.map(row => row.dataset)].map(d => d.name).filter(Boolean));
        project.replaceChildren(new Option('全部项目',''), ...[...names].map(name => new Option(name,name)));
        if (names.has(selected)) project.value = selected;
    }
    updateProjectOptions();
    function line(container, label, amount, color) {
        const item = document.createElement('div'), text = document.createElement('span'), value = document.createElement('b');
        item.className = 'exp-line';
        text.textContent = label;
        value.textContent = amount;
        if (color) text.style.borderLeft = '4px solid ' + color;
        item.append(text, value);
        container.append(item);
    }
    function draw() {
        const confirmed = rows.map(row => row.dataset).filter(d => d.status === 'CONFIRMED');
        const parts = new Map();
        confirmed.forEach(d => parts.set(d.name, (parts.get(d.name) || 0) + Number(d.amount)));
        const entries = [...parts].filter(([,v]) => v > 0).sort((a,b) => b[1] - a[1]);
        const total = entries.reduce((sum, [,v]) => sum + v, 0);
        const style = getComputedStyle(ledger);
        const color = name => style.getPropertyValue('--' + name).trim();
        const palette = [color('accent'),'#379c91','#df9553','#9581cf','#508db9','#d37082'];
        const legend = $('expLegend');
        legend.replaceChildren();
        entries.forEach(([name, value], i) => line(legend, name, money(value) + ' · ' + (value / total * 100).toFixed(1) + '%', palette[i % palette.length]));
        if (!entries.length) legend.textContent = '本月暂无已确认的正金额支出。';
        const end = ledger.dataset.month, [year, month] = end.split('-').map(Number);
        const labels = Array.from({length:Number(range.value)}, (_, i) =>
            new Date(Date.UTC(year, month - Number(range.value) + i, 1)).toISOString().slice(0,7));
        const values = labels.map(key => {
            if (key === end && batch) return project.value ? parts.get(project.value) ?? null : confirmed.length ? total : null;
            const point = history.find(p => p.month.startsWith(key) && (p.name || '') === project.value);
            return point ? Number(point.total) : null;
        });
        $('expValues').replaceChildren();
        labels.forEach((key, i) => line($('expValues'), key, values[i] == null ? '—' : money(values[i])));
        $('expNote').textContent = (batch ? '末月为暂估，仅含已确认项目。' : '') + '缺失月份留空，同名项目合并。';
        if (!window.Chart) return;
        trend?.destroy();
        pie?.destroy();
        $('expPie').hidden = !entries.length;
        const plugins = {legend:{display:false}, tooltip:{callbacks:{label:ctx => money(ctx.raw)}}};
        if (entries.length) pie = new Chart($('expPie'), {type:'doughnut',data:{labels:entries.map(e => e[0]),
            datasets:[{data:entries.map(e => e[1]),backgroundColor:palette,borderWidth:0}]},
            options:{animation:false,maintainAspectRatio:false,cutout:'70%',plugins}});
        const valueLabels = {
            id:'expenseAmounts',
            afterDatasetsDraw(chart) {
                const ctx = chart.ctx;
                ctx.save();
                ctx.font = '11px system-ui';
                ctx.textAlign = 'center';
                ctx.fillStyle = color('ink');
                const width = chart.chartArea.width / values.length;
                chart.getDatasetMeta(0).data.forEach((bar, index) => {
                    const value = values[index];
                    if (value === null) return;
                    const label = Number(value.toFixed(2)).toLocaleString('zh-CN');
                    if (ctx.measureText(label).width <= width - 2) ctx.fillText(label, bar.x, bar.y - 6);
                });
                ctx.restore();
            }
        };
        trend = new Chart($('expTrend'), {type:'bar',plugins:[valueLabels],data:{labels:labels.map(k => k.slice(2).replace('-','/')),
            datasets:[{data:values,backgroundColor:values.map((_,i) => batch && i === values.length - 1 ? '#df9553' : color('accent')),
                maxBarThickness:38,borderRadius:6}]},
            options:{animation:false,maintainAspectRatio:false,layout:{padding:{top:18}},plugins,scales:{
                y:{beginAtZero:true,grid:{color:color('line')},ticks:{color:color('muted'),precision:2}},
                x:{grid:{display:false},ticks:{color:color('muted'),maxRotation:0}}}}});
    }
    project.onchange = range.onchange = draw;
    window.addEventListener('ledger-theme', draw);
    refresh();
    draw();
})();
