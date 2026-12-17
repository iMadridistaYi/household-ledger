function heroArt(){

 let paths=''
 if(document.documentElement.dataset.skin!=='night'){
  for(let j=0;j<65;j++){
   const t=j/64
   paths+='<path d="M-10 '+(166+t*60)+' C140 '+(120+t*180)+' 255 '+(300-t*190)+' 367 '+(109+t*50)+' S480 '+(-10+t*120)+' 530 '+(65+t*62)+'" stroke="url(#ribbon)" stroke-width="1.25" fill="none" opacity=".63"/>'
  }
 }else{
  paths='<circle cx="435" cy="108" r="79" fill="url(#planet)"/>'
  for(let j=0;j<28;j++)paths+='<ellipse cx="435" cy="108" rx="'+(95+j*3.4)+'" ry="'+(17+j*1.5)+'" transform="rotate(-41 435 108)" stroke="url(#ribbon)" stroke-width=".75" opacity=".62" fill="none"/>'
  for(let j=0;j<54;j++)paths+='<circle cx="'+(287+(j*113)%217)+'" cy="'+((j*73)%196)+'" r="'+(.45+j%4*.28)+'" fill="#fff" opacity=".72"/>'
 }
 return '<svg class="art" aria-hidden="true" viewBox="0 0 500 200" preserveAspectRatio="none"><defs><linearGradient id="ribbon" x1="0" y1="1" x2="1" y2="0"><stop stop-color="#86d9ff" stop-opacity=".06"/><stop offset=".52" stop-color="#737bff"/><stop offset=".84" stop-color="#4adbf7"/><stop offset="1" stop-color="#9484ff"/></linearGradient><radialGradient id="planet" cx=".32" cy=".27"><stop stop-color="#74efff"/><stop offset=".36" stop-color="#497ce2"/><stop offset=".8" stop-color="#383680"/><stop offset="1" stop-color="#171c4e"/></radialGradient></defs>'+paths+'</svg>'
}

(() => {
    for(const link of document.querySelectorAll('.cash-home-flow a.metric')){
        const amount=link.querySelector('.flow-year');
        const row=document.createElement('div');
        row.className=link.className;
        link.className='';
        link.before(row);
        row.append(link);
        const detail=document.createElement('a');
        detail.href='#cashflow-history';
        detail.title='查看逐月收支明细';
        detail.append(amount);
        row.append(detail);
    }
    document.querySelectorAll('a[href="#cashflow-history"],a[href="#debt-expense"]').forEach(a=>{
        a.addEventListener('click',()=>document.querySelector(a.hash).open=true);
    });
    const points = window.ledgerPoints;
    const amount = new Intl.NumberFormat('zh-CN', {style:'currency', currency:'CNY'});
    const range = document.querySelector('#overviewRange');
    const plot = document.querySelector('#assetPlot');
    const empty = document.querySelector('#assetEmpty');
    const draft = document.querySelector('#overview').dataset.draft === 'true';
    const group = document.querySelector('#group');
    let chart, donut;
    function distribution() {
        const by = group.value;
        document.getElementById('distribution-heading').textContent = by === 'types' ? '资产类型分布' : '资产账户分布';
        const detail = document.querySelector('#dist-detail');
        detail.dataset.openDialog = by + '-dialog';
        detail.textContent = by === 'accounts' ? '查看全部账户 ›' : '查看全部类型 ›';
        document.querySelectorAll('[data-legend]').forEach(el => el.hidden = el.dataset.legend !== by);
        const ring = document.querySelector('#ovRing');
        if (!ring || !window.Chart) return;
        const rows = Array.from(document.querySelectorAll('[data-legend="' + by + '"] .legend-row'));
        donut?.destroy();
        donut = new Chart(ring, {
            type:'doughnut',
            data:{labels:rows.map(row => row.querySelector('span').textContent),
                datasets:[{data:rows.map(row => Number(row.dataset.value)),
                    backgroundColor:rows.map(row => getComputedStyle(row.querySelector('i')).backgroundColor),
                    borderWidth:0, spacing:2}]},
            options:{cutout:'74%', maintainAspectRatio:false, plugins:{
                legend:{display:false},
                tooltip:{callbacks:{label:c=>amount.format(c.parsed)}}
            }}
        });
    }
    function trend() {
        chart?.destroy();
        const selected = points.slice(-Number(range.value));
        const period = selected.slice(Math.max(0,selected.findIndex(point=>point.net!=null)));
        const available = period.filter(point => point.net != null);
        const night = document.documentElement.dataset.skin === 'night';
        plot.hidden = available.length < 2;
        empty.hidden = !plot.hidden;
        if (plot.hidden) {
            const point = available[0];
            empty.querySelector('strong').textContent = point ? point.month + ' · ' + amount.format(point.net) : '暂无盘点数据';
            empty.querySelector('span').textContent = point ? '再盘点一个月即可比较变化' : '完成账户核对后查看净资产和总资产趋势';
            return;
        }
        const line = (key, label, color) => ({
            label, data:period.map(row => row[key]), borderColor:color, pointBackgroundColor:color,
            segment:{borderDash:c=>draft && c.p1DataIndex===period.length-1 ? [5,5] : undefined},
            fill:key==='net'?'origin':false,
            backgroundColor:color+'12',
            borderWidth:2.5, cubicInterpolationMode:"monotone", pointRadius:3, pointHoverRadius:6, spanGaps:false
        });
        chart = new Chart(plot.querySelector('canvas'), {
            type:'line',
            data:{labels:period.map(r=>r.month), datasets:[
                line('net','净资产',night?'#60eaff':'#4366ed'),
                line('assets','总资产',night?'#b398fc':'#108c9e')
            ]},
            options:{responsive:true,maintainAspectRatio:false,interaction:{intersect:false,mode:'index'},
                plugins:{legend:{position:'top',align:'start',labels:{usePointStyle:true,boxWidth:8,boxHeight:8}},
                    tooltip:{callbacks:{label:c=>c.dataset.label+' '+amount.format(c.raw)}}},
                scales:{x:{grid:{display:false},ticks:{maxRotation:0,callback:(_,i)=>period[i].month.slice(2).replace('-','/')}},y:{ticks:{callback:v=>Math.abs(v)>=10000?v/10000+'万':v}}}}
        });
    }
    function decorate() {
        document.querySelectorAll('.home-metrics .art, .inv-summary .art').forEach(node=>node.remove());
        document.querySelector('.inv-summary .hero').insertAdjacentHTML('beforeend',heroArt());
        const getters = [p=>p.income,p=>p.spending,p=>p.reopened||p.income===null||p.spending===null?null:p.income-p.spending];
        document.querySelectorAll('.home-metrics .metric:not(.hero)').forEach((card,i)=>{
            const values = points.slice(-8).map(getters[i]);
            const data = values.filter(v=>v!=null);
            if (data.length<3) return;
            const min = Math.min(...data);
            const first = values.findIndex(n=>n!=null);
            const scale = 24 / (Math.max(...data)-min || 1);
            let path = '';
            values.forEach((v,j)=>{
                if(v==null)return;
                const command=values[j-1]==null?'M':'L';
                path += command + (300*(j-first)/(values.length-1-first)) + ' ' + (31-(v-min)*scale);
            });
            const color=['var(--good)','#9577df','var(--accent)'][i];
            card.insertAdjacentHTML('beforeend','<svg class="art spark" viewBox="0 0 300 36" aria-hidden="true" preserveAspectRatio="none"><path fill="none" stroke="'+color+'" stroke-width="1.7" vector-effect="non-scaling-stroke" d="'+path+'"/></svg>');
        });
        if (window.Chart) trend();
        distribution();
    }
    document.querySelectorAll('.ov-bars i[data-height]').forEach(bar => {
        bar.style.height = Math.max(4, Number(bar.dataset.height)) + '%';
    });
    range.addEventListener('change',trend);
    group.addEventListener('change', distribution);
    document.querySelectorAll('#overview a[href^="#"]').forEach(link => {
        link.addEventListener('click', () => document.querySelector(link.hash).open = true);
    });
    document.querySelectorAll('[data-point]').forEach(button => {
        button.addEventListener('click', () => {
            document.getElementById('cashflow-history').open = true;
            const row = document.getElementById(button.dataset.point);
            row.focus({preventScroll:true});
            row.scrollIntoView({block:'center',inline:'nearest'});
        });
    });
    window.addEventListener('pageshow', event => {
        if (event.persisted) location.reload();
    });
    window.addEventListener('ledger-theme',decorate);
    decorate();
})();
