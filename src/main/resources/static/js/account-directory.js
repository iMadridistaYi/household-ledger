(() => {
    'use strict';
    const byId = id => document.getElementById(id);
    const root = byId('account-settings');
    const cards = byId('management-list');
    const overview = byId('ad-groups');
    const search = byId('mg-account-search');
    const owner = byId('ad-owner');
    const fold = byId('ad-fold');
    const clear = byId('ad-clear');
    const empty = byId('mg-account-empty');
    const profile = byId('ad-info');
    const mobile = matchMedia('(max-width: 620px)');
    const groups = [
        {id:'cash', label:'银行与现金', kinds:['CASH']},
        {id:'investment', label:'股票与基金', kinds:['STOCK','FUND']},
        {id:'debt', label:'负债', kinds:['LOAN','MORTGAGE','CAR_LOAN','CREDIT_CARD']},
        {id:'insurance', label:'保险与年金', kinds:['INSURANCE']},
        {id:'gold', label:'黄金与积存金', kinds:['GOLD','WEALTH_GOLD']},
        {id:'other', label:'房产及其他资产', kinds:['PROPERTY','RECEIVABLE','OTHER']}
    ];
    const groupByKind = new Map(groups.flatMap(group => group.kinds.map(kind => [kind, group.id])));
    const expanded = new Map();
    const views = [...root.querySelectorAll('[data-view]')];
    let category = 'all';
    let view = 'groups';

    function element(tag, className, value) {
        const node = document.createElement(tag);
        if (className) node.className = className;
        if (value !== undefined) node.textContent = value;
        return node;
    }

    const tabs = [['all','全部'], ...groups.map(group => [group.id, group.label])].map(([id, label]) => {
        const button = element('button', 'secondary', label);
        const count = element('span', 'ad-tab-count');
        button.type = 'button';
        button.append(count);
        button.addEventListener('click', () => {
            category = id;
            render();
        });
        root.querySelector('.ad-tabs').append(button);
        return {id, button, count};
    });

    function text(card, selector) {
        return card.querySelector(selector)?.textContent.trim() || '';
    }

    function openProfile(card) {
        byId('ad-info-title').textContent = card.dataset.accountName;
        const facts = [
            ['账户类型', text(card, '[data-account-type]')],
            ['账户编号', card.dataset.kind === 'LOAN' ? '#' + card.dataset.accountId : ''],
            ['归属', text(card, '[data-owner-name]')],
            ['生效月份', card.querySelector('[data-effective]').dataset.effective],
            ['状态', text(card, '[data-status]')],
            ['现金资产', text(card, '[data-cash-rule]')],
            ['停用月份', card.querySelector('[data-inactive]')?.dataset.inactive],
            ['欠款对象', text(card, '[data-creditor]')],
            ['剩余本金', text(card, '[data-loan-balance]')]
        ];
        const entries = facts.filter(([, value]) => value).map(([label, value]) => {
            const fact = element('div');
            fact.append(element('dt', '', label), element('dd', '', value));
            return fact;
        });
        profile.querySelector('dl').replaceChildren(...entries);
        const actions = [...card.querySelectorAll('.mg-card-footer button')].reverse().map(button => {
            const action = button.cloneNode(true);
            if (action.dataset.openDialog === 'account-' + card.dataset.accountId) action.className = 'primary';
            return action;
        });
        profile.querySelector('.ad-list-actions').replaceChildren(...actions);
        profile.showModal();
    }

    function row(card) {
        const name = card.dataset.accountName;
        const button = element('button', 'text-button');
        button.type = 'button';
        button.title = name;
        button.setAttribute('aria-label', '查看' + name);
        const editor = card.querySelector('.mg-card-footer [data-open-dialog^="account-"]');
        if (editor) button.dataset.accountEditor = editor.dataset.openDialog;
        const description = element('span', 'ad-description');
        const metadata = card.querySelector('.ad-account-meta').cloneNode(true);
        if (text(card,'[data-status]') === '已停用') metadata.append(element('small','ad-dormant','已停用'));
        description.append(element('strong','',name), metadata);
        const cashTag = metadata.querySelector('[data-cash-rule]');
        if (cashTag) button.setAttribute('aria-description', cashTag.textContent);
        const ownerName = text(card,'[data-owner-name]');
        const ownerChip = element('span','ad-owner-chip',ownerName);
        ownerChip.title = ownerName;
        button.append(description, ownerChip);
        const balance = text(card,'[data-loan-balance]');
        if (balance) button.append(element('span','ad-loan','尚欠 ' + balance));
        const arrow = element('span','ad-chevron');
        arrow.setAttribute('aria-hidden','true');
        button.append(arrow);
        button.addEventListener('click', () => openProfile(card));
        return button;
    }

    function groupCard(group, items, open) {
        const section = element('details', 'ad-group');
        section.dataset.block = group.id;
        section.open = open;
        const header = element('summary', 'ad-group-summary');
        const mark = element('span', 'ad-group-mark');
        mark.setAttribute('aria-hidden','true');
        header.append(mark, element('strong','',group.label), element('span','ad-badge',items.length + ' 个'));
        const rows = element('div', 'ad-rows');
        rows.append(...items.map(row));
        section.append(header, rows);
        header.addEventListener('click', () => expanded.set(group.id, !section.open));
        section.addEventListener('toggle', () => { if (section.isConnected) updateFold(); });
        return section;
    }

    function updateFold() {
        const sections = [...overview.children];
        fold.hidden = view !== 'groups' || sections.length < 2;
        fold.textContent = sections.every(section => section.open) ? '收起全部分组' : '展开全部分组';
    }

    const preferenceKey='accounts:'+document.body.dataset.preference;
    try {
        const p=JSON.parse(localStorage.getItem(preferenceKey));
        if(p && [...owner.options].some(o=>o.value===p.owner)){
            owner.value=p.owner;
            if(groups.some(g=>g.id===p.category) && [...cards.querySelectorAll('[data-account-id]')].some(
                c=>groupByKind.get(c.dataset.kind)===p.category && (!p.owner||c.dataset.owner===p.owner))) category=p.category;
        }
    }catch{}
    function render() {
        try{localStorage.setItem(preferenceKey,JSON.stringify({owner:owner.value,category}));}catch{}
        const all = [...cards.querySelectorAll('[data-account-id]')];
        const needle = search.value.trim().toLowerCase();
        const matched = new Map(groups.map(group => [group.id, []]));
        let count = 0;
        let matchedCount = 0;
        for (const card of all) {
            const group = groupByKind.get(card.dataset.kind) || 'other';
            const searchable = [card.dataset.accountName, text(card,'[data-account-type]'), text(card,'[data-creditor]')];
            const matches = (!owner.value || owner.value === card.dataset.owner) &&
                searchable.some(value => value.toLowerCase().includes(needle));
            if (matches) {
                matched.get(group).push(card);
                matchedCount++;
            }
            const visible = matches && (category === 'all' || category === group);
            if (visible) count++;
            card.hidden = view !== 'cards' || !visible;
        }
        const shown = groups.filter(group => matched.get(group.id).length && (category === 'all' || category === group.id));
        const single = shown.length === 1;
        for (const {id, button, count: badge} of tabs) {
            button.setAttribute('aria-pressed', String(id === category));
            badge.textContent = id === 'all' ? matchedCount : matched.get(id).length;
        }
        overview.dataset.single = String(single);
        overview.replaceChildren(...(view === 'groups' ? shown.map((group, index) => {
            const open = single || (expanded.get(group.id) ?? (needle || owner.value || !mobile.matches || index === 0));
            return groupCard(group, matched.get(group.id), Boolean(open));
        }) : []));
        overview.hidden = view !== 'groups' || count === 0;
        cards.classList.toggle('ad-cards-hidden', view !== 'cards' || count === 0);
        byId('ad-count').textContent = '显示 ' + count + ' / ' + all.length + ' 个账户';
        empty.textContent = all.length ? '没有符合条件的账户。' : '还没有账户。';
        empty.hidden = count > 0;
        clear.hidden = category === 'all' && !owner.value && !search.value;
        views.forEach(button => button.setAttribute('aria-pressed', String(view === button.dataset.view)));
        updateFold();
    }

    clear.addEventListener('click', () => {
        search.value = '';
        owner.value = '';
        category = 'all';
        render();
        search.focus({preventScroll:true});
    });
    fold.addEventListener('click', () => {
        const sections = [...overview.children];
        const open = !sections.every(section => section.open);
        sections.forEach(section => {
            section.open = open;
            expanded.set(section.dataset.block, open);
        });
        updateFold();
    });
    views.forEach(button => button.addEventListener('click', () => {
        view = button.dataset.view;
        render();
    }));
    profile.addEventListener('click', event => {
        if (event.target.closest('[data-open-dialog]')) profile.close();
    });
    search.addEventListener('input', render);
    owner.addEventListener('change', render);
    mobile.addEventListener('change', () => { expanded.clear(); render(); });
    root.addEventListener('ledger-management-updated', render);
    render();
})();
