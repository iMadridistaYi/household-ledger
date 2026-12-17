(() => {
    const board = document.querySelector('.inv-board');
    if (!board) return;
    const get = id => document.getElementById('inv-' + id);
    const rows = [...board.querySelectorAll('.inv-row')];
    const groups = [...board.querySelectorAll('.inv-group')].map(group => ({
        group, rows: [...group.querySelectorAll('.inv-row')], count: group.querySelector('.inv-group-count')
    }));
    const forms = [...board.querySelectorAll('form.inv-line')];
    const byId = new Map(forms.map(form => [form.elements.id.value, form]));
    const progress = get('progress');
    const preview = get('preview');
    const dirty = new Set();
    const generation = new Map();
    const pending = row => row.dataset.confirmed !== 'true' || dirty.has(row.querySelector('form'));
    let onlyPending = false;
    let saving = 0;
    let queue = Promise.resolve();

    const pref='inventory:'+document.body.dataset.preference;
    const ownerSelect=get('owner');
    if(document.getElementById('inventory').dataset.overview!=='true') try {
        const p=JSON.parse(localStorage.getItem(pref));
        if(p && [...ownerSelect.options].some(o=>o.value===p.owner)){
            ownerSelect.value=p.owner;
            onlyPending=p.pending===true;
        }
    } catch {}
    function remember(){
        try {localStorage.setItem(pref,JSON.stringify({owner:ownerSelect.value,pending:onlyPending}));}catch{}
        filter();
    }
    function updateGroups() {
        const remaining=rows.filter(pending).length;
        progress.value=rows.length-remaining;
        get('count').textContent=progress.value+' / '+progress.max;
        get('problem').hidden=!remaining;
        get('problem').textContent=(dirty.size?dirty.size+' 项修改未保存':remaining+' 项待核对')+' · 定位';

        for (const {group, rows, count} of groups) {
            const visible = rows.filter(row => !row.hidden);
            group.hidden = visible.length === 0;
            count.textContent = visible.filter(pending).length + ' 待核对 · ' + visible.length + ' 个';
        }
    }
    function filter() {
        const owner = get('owner').value;
        for (const row of rows) {
            row.hidden = Boolean(owner && row.dataset.owner !== owner) || (onlyPending && !pending(row));
        }
        updateGroups();
        get('empty').hidden = rows.some(row => !row.hidden);
        get('all').setAttribute('aria-pressed', String(!onlyPending));
        get('pending').setAttribute('aria-pressed', String(onlyPending));
    }
    function focusPending(after = -1) {
        const candidates = rows.slice(after + 1);
        for (const row of candidates) {
            if (row.hidden || !pending(row)) continue;
            const field = row.querySelector('input.balance:enabled, .inv-gold form[action$="/balance"] input[type=number]');
            if (!field) continue;
            const details = field.closest('details');
            if (details) details.open = true;
            field.focus({preventScroll: true});
            const bounds = field.getBoundingClientRect();
            if (bounds.top < 0 || bounds.bottom > window.innerHeight) {
                field.scrollIntoView({block: 'nearest', inline: 'nearest'});
            }
            field.select();
            return true;
        }
        return false;
    }
    get('owner').onchange = remember;
    get('problem').onclick=()=>{
        ownerSelect.value=''; onlyPending=false;filter();
        const first=dirty.values().next().value;
        if(first) first.elements.amount.focus();
        else focusPending();
    };
    get('all').onclick = () => { onlyPending = false; ownerSelect.value=''; remember(); };
    get('pending').onclick = () => { onlyPending = true; remember(); };
    get('next').onclick = () => {
        if(!focusPending() && rows.some(pending)) get('problem').click();
        get('message').textContent = rows.some(pending) ? '' : '全部账户已核对。';
    };

    const yuan = value => '¥' + new Intl.NumberFormat('zh-CN', {
        minimumFractionDigits: 2, maximumFractionDigits: 2
    }).format(value);
    function controls() {
        get('submit').disabled = saving > 0 || dirty.size > 0 || progress.value !== progress.max;
        get('carry').disabled = saving > 0;
    }
    function status(form, text, saved = null) {
        const record = form.querySelector('.inv-record');
        const pill = record.querySelector('.pill');
        pill.querySelector('span').textContent = text;
        pill.classList.toggle('done', Boolean(saved));
        record.querySelector('.inv-checker').textContent = saved?.checker ?? '';
        record.querySelector('.inv-checked-at').textContent = saved?.checkedAt ?? '';
    }
    function apply(result, versions) {
        for (const field of board.querySelectorAll('input[name=revision]')) field.value = result.revision;
        progress.value = progress.max - result.pending;
        get('count').textContent = progress.value + ' / ' + progress.max;
        for (const name of ['assets', 'debts', 'net']) get(name).textContent = result[name] == null ? '待核对' : yuan(result[name]);
        get('estimate').hidden = !result.pending;
        get('basis').textContent = result.basis;
        const cash = result.cash;
        document.getElementById('cash-total').textContent = cash.awaitingBalance ? '待核对' : yuan(cash.total);
        document.getElementById('cash-estimate').hidden = !cash.estimated;
        document.getElementById('cash-empty').hidden = cash.lines.length > 0;
        document.getElementById('cash-table').hidden = cash.lines.length === 0;
        const review = document.getElementById('cash-review');
        review.hidden = !cash.review;
        review.textContent = cash.review + ' 个资产账户待确认归类，仍计入总资产。';
        document.getElementById('cash-lines').replaceChildren(...cash.lines.map(line => {
            const row = document.createElement('tr');
            for (const value of [line.name, line.basis, line.amount == null ? '—' : yuan(line.amount)]) {
                row.insertCell().textContent = value;
            }
            return row;
        }));
        const own=new Set(result.saved.map(r=>r.id));
        for (const saved of result.confirmedRows) {
            const form = byId.get(saved.id);
            if(!form || (!own.has(saved.id) && dirty.has(form))) continue;
            if(!own.has(saved.id) && form.contains(document.activeElement) && form.elements.stamp.value!==saved.stamp){
                dirty.add(form);
                status(form,'请核对');
                form.querySelector('.inv-error').textContent='家人已更新此项，确认时可对比金额。';
                continue;
            }
            form.elements.stamp.value=saved.stamp;
            form.closest('article').dataset.confirmed = 'true';
            form.elements.reference?.remove();
            form.elements.amount.required = true;
            form.elements.amount.placeholder = '本月余额';
            if (own.has(saved.id) && generation.get(form) !== versions.get(form)) continue;
            form.elements.amount.value = saved.amount;
            form.elements.amount.defaultValue = saved.amount;
            form.elements.note.value = saved.note || '';
            dirty.delete(form);
            status(form, '已核对', saved);
            form.querySelector('.inv-error').textContent = '';
        }
    }

    function resolveConflict(form,latest){
        const dialog=get('conflict'), current=latest.saved[0], amount=form.elements.amount;
        dialog.querySelector('p').textContent='原金额 '+(amount.defaultValue||'未填')+'，'+current.checker+' 已核对为 '+current.amount+
            '（备注 '+(current.note||'无')+'）。你的输入 '+(amount.value||'沿用参考余额')+'（备注 '+(form.elements.note.value||'无')+'）。';
        return new Promise(resolve=>{
            dialog.onclose=()=>resolve(dialog.returnValue);
            dialog.returnValue='';
            for(const name of ['adopt','replace','back']) get(name).onclick=()=>dialog.close(name);
            dialog.showModal();
        });
    }
    function save(form, selected) {
        const bulk = form === preview.querySelector('form');
        const body = new URLSearchParams(new FormData(form));
        const versions = new Map(selected.map(f => [f, generation.get(f)]));
        if (bulk) {
            for (const item of selected) {
                body.append('id', item.elements.id.value);
                body.append('reference', item.elements.reference.value);
            }
        }
        for (const item of selected) status(item, '保存中');
        saving++;
        controls();
        get('message').textContent = '';
        queue = queue.then(async () => {
            // Capture edits on submit, but use the revision from the last completed write.
            body.set('revision', form.elements.revision.value);
            if(!bulk) body.set('stamp',form.elements.stamp.value);
            const response = await fetch(form.action, {
                method: 'POST', body, headers: {Accept: 'application/json', 'X-Requested-With': 'XMLHttpRequest'}
            });
            if (response.redirected || [401, 403].includes(response.status)) throw Error('登录已过期，请重新登录。');
            const result = await response.json().catch(() => null);
            if(!bulk && response.status===409 && result?.saved?.length){
                if(generation.get(form)!==versions.get(form)) throw Error('输入已变化，请重新确认。');
                const choice=await resolveConflict(form,result);
                if(choice==='adopt'){apply(result,versions);filter();return;}
                if(choice==='replace'){
                    form.elements.stamp.value=result.saved[0].stamp;
                    save(form,[form]);return;
                }
                throw Error('本行有冲突，已保留你的输入。');
            }
            if (!response.ok || !result?.saved) throw Error(result?.message ||
                (response.status === 409 ? '账期已更新，请刷新后重试。' : '未能保存，请检查输入后重试。'));
            const advance = !bulk && form.contains(document.activeElement) && generation.get(form) === versions.get(form);
            apply(result, versions);
            filter();
            if (advance) focusPending(rows.indexOf(form.closest('article')));
            if (bulk) get('message').textContent = '已沿用 ' + selected.length + ' 个账户的余额。';
        }).catch(error => {
            const message = error instanceof TypeError ? '未能确认保存结果，请检查网络后重试。' : error.message;
            if (bulk) get('message').textContent = message;
            if(!bulk && form.contains(document.activeElement)) form.elements.amount.focus();
            for (const item of selected) {
                if(!bulk) dirty.add(item);
                status(item, '未保存');
                item.querySelector('.inv-error').textContent = message;
            }
        }).finally(() => { saving--; updateGroups(); controls(); });
    }

    for (const form of forms) {
        form.addEventListener('input', () => {
            dirty.add(form);
            generation.set(form, (generation.get(form) || 0) + 1);
            status(form, '未保存');
            form.querySelector('.inv-error').textContent = '';
            updateGroups();
            controls();
        });
        form.onsubmit = event => {
            event.preventDefault();
            save(form, [form]);
        };
    }

    let candidates = [];
    get('carry').onclick = () => {
        candidates = forms.filter(form => !form.closest('article').hidden && form.elements.reference &&
            !form.elements.amount.disabled && !form.elements.amount.value && !form.elements.amount.validity.badInput &&
            !form.elements.note.value && !dirty.has(form));
        if (!candidates.length) {
            get('message').textContent = '当前筛选下没有可沿用的空白项。';
            return;
        }
        const list = preview.querySelector('ul');
        list.replaceChildren();
        for (const form of candidates) {
            const li = document.createElement('li');
            const name = document.createElement('span');
            const amount = document.createElement('strong');
            name.textContent = form.querySelector('.inv-account strong').textContent + ' · ' +
                form.querySelector('.inv-person').textContent;
            amount.textContent = yuan(form.elements.reference.value);
            li.append(name, amount);
            list.append(li);
        }
        preview.showModal();
    };
    preview.querySelector('.secondary').onclick = () => preview.close();
    preview.querySelector('form').onsubmit = event => {
        event.preventDefault();
        preview.close();
        save(event.currentTarget, candidates);
    };
    window.addEventListener('beforeunload', event => {
        if (saving || dirty.size) {
            event.preventDefault();
            event.returnValue = true;
        }
    });
    filter();
    controls();
    if (document.getElementById('inventory').dataset.overview === 'true' && !document.querySelector('.notice.problem')) {
        if (rows.some(pending)) focusPending();
        else get('submit').focus();
    }
})();
