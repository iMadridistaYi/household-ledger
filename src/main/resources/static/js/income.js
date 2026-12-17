(() => {
'use strict';
const $ = id => document.getElementById(id);
const data = $('income-data').dataset;
const year = Number(data.month.slice(0,4)), current = Number(data.month.slice(-2));
const people = [...document.querySelectorAll('#income-data i')].map(e => e.dataset);
const rows = [...document.querySelectorAll('#income-data b')].map(e => e.dataset);
const items = Array.from({length:13}, (_,i) => i+1);
const label = i => i === 13 ? '年终奖' : i+'月';
const period = i => i === 13 ? 'bonus' : year+'-'+String(i).padStart(2,'0');
const bonusRow = r => r.period==='bonus';
const accrual = r => bonusRow(r) ? r.paid : r.period;
const annual = rows.filter(r => (accrual(r)||r.year).slice(0,4)===String(year));

const keyPrefix = 'income:'+document.body.dataset.preference+':';
function remember(select) {
    try {
        const value=localStorage.getItem(keyPrefix+select.id);
        if([...select.options].some(o=>o.value===value)) select.value=value;
    } catch {}
    select.addEventListener('change',()=>{try{ localStorage.setItem(keyPrefix+select.id,select.value); }catch{}});
}
const find = (id,i) => rows.find(r => r.id === id && r.period === period(i) && (i!==13 || Number(r.year)===year));
const person = id => people.find(m => m.id === id);
const display = m => m.name + (people.filter(p=>p.name===m.name).length>1?' (#'+m.id+')':'') + (m.active==='true'?'':' · 已停用');
const enabled = m => m.active === 'true';
const shown = people.filter(m => enabled(m) || rows.some(r=>r.id===m.id));
const cents = raw => {
    const [integer, fraction=''] = String(raw || '0').split('.');
    return BigInt(integer)*100n + BigInt(fraction.padEnd(2,'0'));
};
const fmt = n => (n/100n).toLocaleString('zh-CN')+'.'+String(n%100n).padStart(2,'0');
const total = (list,key) => list.reduce((s,r)=>s+cents(r[key]),0n);
const sum = (list,key) => list.length ? fmt(total(list,key)) : '—';
function node(tag,text) {
    const element = document.createElement(tag);
    element.textContent = text;
    return element;
}
function tr(section,values,tag='td') {
    const row = section.insertRow();
    const hasActions = section.parentElement.classList.contains('has-actions');
    for (const value of values) {
        const cell = document.createElement(tag);
        cell.append(value);
        row.append(cell);
    }
    if (hasActions) row.lastElementChild.classList.add('table-action');
}
function table(element,titles) {
    element.replaceChildren();
    element.classList.toggle('has-actions', titles.at(-1) === '操作');
    tr(element.createTHead(),titles,'th');
    return element.createTBody();
}
const keys = ['a','b','c','d','gross','net'];
const titles = ['税前工资','到手工资','其他收入','单位缴公积金','税前收入','到手收入','操作'];
function salary(body,title,id,i) {
    const r = find(id,i);
    const future = i!==13 && period(i)>data.now;
    const values = keys.map(k => r?.[k]!=null ? fmt(cents(r[k])) : '—');
    if (!r) values[0] = future ? '未到月份' : '未录入';
    else if (r.a==null) values[0] = '历史汇总';
    const matches=annual.filter(x=>x.id===id && (i===13?bonusRow(x):accrual(x)===period(i)));
    if(i===13) {
        values.splice(0,6,'—','—','—','—',sum(matches,'gross'),sum(matches,'net'));
        title=awardLabel(matches);
    } else if(matches.some(bonusRow)){
        values.splice(4,2,sum(matches,'gross'),sum(matches,'net'));
        title+=' · 含奖金';
    }
    let action = '—';
    if (i !== 13 && enabled(person(id)) && !future) {
        action = node('button',r ? '编辑' : '录入');
        action.className = 'inc-edit';
        action.onclick = () => edit(id,i);
        action.setAttribute('aria-label',action.textContent+' '+display(person(id))+' '+label(i));
    }
    tr(body,[title,...values,action]);
}
function awardLabel(list) {
    return '年终奖'+(list.length?'（已计入） '+[...new Set(list.map(r=>
        (r.year!==String(year)?r.year+' 年奖 · ':'')+(r.paid||'到账月待补充')))].join('、'):'');
}
function totals(list) {
    const wages=list.filter(r=>!bonusRow(r));
    return keys.map(k => ['gross','net'].includes(k) ? sum(list,k)
        : wages.some(r=>r.a==null) ? '—' : sum(wages.filter(r=>r[k]!=null),k));
}
function footer(el,title,list,actions = true) {
    const values = [title,...totals(list)];
    if (actions) values.push('');
    tr(el.createTFoot(),values);
}
const owner = $('annual-member'), trendMember = $('income-person'), who = $('income-member'), when = $('income-item');
for (const m of shown) {
    for (const select of [owner,trendMember]) select.add(new Option(display(m),m.id));
    if (enabled(m)) {
        who.add(new Option(display(m),m.id));
        $('income-family').append(new Option(m.name,m.name));
    }
}
for (const i of items) if(i===13 || period(i)<=data.now) when.add(new Option(label(i),String(i)));
const filters=[owner,trendMember,$('income-range'),$('income-basis')];
filters.forEach(remember);
const resetFilters=node('button','重置筛选');
resetFilters.className='text-button';
owner.after(resetFilters);
resetFilters.type='button';
resetFilters.onclick=()=>{for(const s of filters){s.selectedIndex=0;s.dispatchEvent(new Event('change'));}};
const storedMember = new URLSearchParams(location.search).get('annualMember');
if ([...owner.options].some(option => option.value === storedMember)) owner.value = storedMember;
for (const k of ['gross','net']) {
    const bonuses = annual.filter(r=>r.period==='bonus');
    $('year-'+k).textContent = annual.length ? '¥'+sum(annual,k) : '未录入';
    $('bonus-'+k).textContent = bonuses.length ? '含年终奖 ¥'+sum(bonuses,k) : '年终奖未录入';
}
const monthBody = table($('month-pay'),['成员',...titles]);
for(const m of shown) if(enabled(m) || annual.some(r=>r.id===m.id && accrual(r)===data.month)) salary(monthBody,display(m),m.id,current);
footer($('month-pay'),'全家合计',annual.filter(r=>accrual(r)===data.month));
function renderYear() {
    const member = owner.value;
    const body = table($('year-pay'),['项目',...(member ? titles : titles.slice(0,-1))]);
    const records = member ? annual.filter(r=>r.id===member) : annual;
    for (const i of items) {
        if (member) {
            salary(body,label(i),member,i);
        } else {
            const matches = records.filter(r=>i===13?bonusRow(r):accrual(r)===period(i));
            const values = totals(matches);
            if (!matches.length) values[0] = i!==13 && period(i)>data.now ? '未到月份' : '未录入';
            else if (matches.some(row=>row.a==null)) values[0] = '含历史汇总';
            if(i!==13 && matches.length && matches.every(bonusRow)) values[0]='未录入';
            tr(body,[i===13?awardLabel(matches):label(i)+(matches.some(bonusRow)?' · 含奖金':''),...values]);
        }
    }
    footer($('year-pay'),'年度合计',records,Boolean(member));
    $('annual-note').hidden = Boolean(member);
}
owner.onchange = () => {
    const url = new URL(location.href);
    if (owner.value) url.searchParams.set('annualMember', owner.value);
    else url.searchParams.delete('annualMember');
    history.replaceState(null,'',url);
    renderYear();
};
renderYear();

const palette = ['#418bea','#17b5a2','#f3a456','#9277e5','#db639a','#7bb753','#37a7cf'];
let trend, shares;
function monthly(p,id,k){
    const list=rows.filter(r=>accrual(r)===p && r.id===id);
    return list.length?Number(total(list,k))/100:null;
}
function charts() {
    trend?.destroy();
    shares?.destroy();
    const id = trendMember.value, key = $('income-basis').value, span = Number($('income-range').value);
    $('income-basis').hidden = !!id;
    const months = Array.from({length:span},(_,n)=>{
        const d = new Date(Date.UTC(year,current-span+n,1));
        return d.toISOString().slice(0,7);
    });
    const color = getComputedStyle(document.documentElement).getPropertyValue('--muted').trim() || '#758599';
    const opts = {responsive:true,maintainAspectRatio:false,animation:false};
    const sets = (id?['gross','net']:shown.map(m=>m.id)).map((field,i)=>{
        const values = months.map(p=>monthly(p,id||field,id?field:key));
        return {label:id?(i?'到手':'税前'):display(person(field)),data:values.map(v=>v==null?null:Number(v)),
            borderColor:palette[i%palette.length],backgroundColor:palette[i%palette.length],borderRadius:5,maxBarThickness:42};
    });
    const missing = months.filter((_,j)=>sets.every(s=>s.data[j]==null));
    $('trend-note').textContent = months[0]+' 至 '+months.at(-1)+' · 含到账月份已明确的年终奖'+
        (missing.length?' · 未录入 '+missing.join('、'):'')+
        (span-missing.length===1?' · 仅一个月有记录':'');
    if(window.Chart) trend = new Chart($('income-trend'),{
        type:id?'line':'bar',data:{labels:months.map(m=>m.slice(2).replace('-','/')),datasets:sets},
        options:{...opts,interaction:{mode:'index',intersect:false},plugins:{legend:{labels:{color,usePointStyle:true}}},
            scales:{x:{stacked:!id,ticks:{color},grid:{display:false}},y:{stacked:!id,ticks:{color},beginAtZero:true}}}
    });
    const pie = $('income-shares');
    const all = total(annual,key);
    pie.parentElement.hidden = !!id || !all;
    $('income-side').textContent = id ? display(person(id))+' · 月度收入' : '成员收入占比';
    $('side-note').textContent = id ? '单位为元' : year+' 年累计'+(key==='net'?'到手':'税前')+' · 含年终奖'+(!all?' · 暂无可计算占比的收入':'');
    const body = table($('income-breakdown'),id?['月份','税前','到手']:['成员','金额','占比']);
    if (id) {
        for(const p of months.reverse()) {
            const group=rows.filter(r=>accrual(r)===p && r.id===id);
            tr(body,[p,group.length?sum(group,'gross'):'未录入',sum(group,'net')]);
        }
    } else {
        const values = shown.map(m=>{
            const list = annual.filter(r=>r.id===m.id), value=Number(total(list,key));
            tr(body,[display(m),list.length?sum(list,key):'未录入',all&&list.length?(value/Number(all)*100).toFixed(1)+'%':'—']);
            return value/100;
        });
        if (all && window.Chart) shares = new Chart(pie,{type:'pie',
            data:{labels:shown.map(display),datasets:[{data:values,backgroundColor:palette,borderWidth:1}]},
            options:{...opts,plugins:{legend:{position:'right',labels:{color,usePointStyle:true}}}}});
    }
}
for(const select of [trendMember,$('income-range'),$('income-basis')]) select.onchange = charts;
window.addEventListener('ledger-theme',charts);
charts();

async function post(route,payload) {
    const r = await fetch(data.url+route,{method:'POST',headers:{'Content-Type':'application/json',[data.header]:data.csrf},body:JSON.stringify(payload)});
    if (r.redirected || [401,403].includes(r.status)) throw Error('会话失效，请重新登录');
    const result = await r.json().catch(()=>null);
    if (!r.ok || !result) throw Error(result?.problem||'保存失败，请检查网络后重试');
    return result;
}
function report(dialog,message='') { dialog.querySelector('[role=alert]').textContent = message; }
for(const btn of document.querySelectorAll('#income-page [data-close]')) btn.onclick = ()=>btn.closest('dialog').close();
const editor = $('income-editor'), form = $('pay-form');
const fields = [...form.querySelectorAll('input[name]')], paid=$('bonus-paid');
const drafts=new Map();
const draftKey=()=>who.value+':'+when.value;
let savingIncome=false;
let original;
function track(){
    const values=[...fields.map(f=>f.value),paid.value];
    if(JSON.stringify(values)===original) drafts.delete(draftKey());
    else drafts.set(draftKey(),values);
    compute();
}
const discard=()=>!savingIncome && (!drafts.size || confirm('还有未保存的收入，确定放弃全部草稿吗？'));
editor.querySelectorAll('[data-close]').forEach(btn=>btn.onclick=()=>{if(discard()){drafts.clear();editor.close();}});
editor.addEventListener('cancel',e=>{if(!discard())e.preventDefault();else drafts.clear();});
window.addEventListener('beforeunload',e=>{if(drafts.size){e.preventDefault();e.returnValue='';}});
paid.oninput=track;
function inputRow(item,values) {
    return {item,salaryGross:values[0],salaryNet:values[1],otherIncome:values[2]||'',employerFund:values[3]||''};
}
function compute() {
    const vals=fields.map(f=>f.value.trim());
    if(!vals.every(v=>!v || /^\d{1,16}(\.\d{1,2})?$/.test(v))) {
        $('income-result').textContent='请填写非负金额，最多两位小数';
        return;
    }
    const [a,b,c,d]=vals.map(cents);
    $('income-result').textContent=vals.some(Boolean)?'税前 ¥'+fmt(a+c+d)+'　到手 ¥'+fmt(b+c+2n*d):'尚未填写金额';
}
function loadEditor() {
    report(editor);
    const i=Number(when.value), r=find(who.value,i), bonus=i===13;
    fields.forEach((f,index)=>{
        f.value = r?.[keys[index]] ?? '';
        f.parentElement.hidden = bonus && index>=2;
        if(index<2) f.previousElementSibling.textContent = (index?'到手':'税前')+(bonus?'年终奖':'工资');
    });
    paid.parentElement.hidden=!bonus;
    paid.required=bonus;
    paid.disabled=!bonus;
    paid.value=bonus?(r?r.paid||'':data.now):'';
    original=JSON.stringify([...fields.map(f=>f.value),paid.value]);
    const draft=drafts.get(draftKey());
    if(draft) [...fields,paid].forEach((f,i)=>f.value=draft[i]);
    $('income-hint').textContent = (r?.author?'上次由 '+display(person(r.author))+' 录入。':'')+
        (r && r.a==null?'历史汇总税前 '+r.gross+'、到手 '+r.net+'。保存后将以明细替换。':'')+
        (bonus?'按到账月计入收入。跨年到账时，统计归入到账年。':'税前为税前工资、其他收入和单位缴公积金之和。到手为到手工资、其他收入和两倍单位缴公积金之和。空项按零计算。');
    compute();
}
function edit(id,i) {
    who.value=id; when.value=String(i);
    loadEditor();
    editor.showModal();
    fields[0].focus();
}
who.onchange = when.onchange = loadEditor;
fields.forEach(f=>f.oninput=track);
$('add-income').onclick=()=>edit(data.me,current);
form.onsubmit=async event=>{
    event.preventDefault();
    const i=Number(when.value), r=find(who.value,i), button=form.querySelector('button');
    if(savingIncome) return;
    savingIncome=true;
    const key=draftKey();
    button.disabled=true;
    who.disabled=when.disabled=true;
    [...fields,paid].forEach(f=>f.readOnly=true);
    try {
        await post(i===13?'/bonus':'',{memberId:who.value,year,version:r?.version||0,row:{...inputRow(i,fields.map(f=>f.value.trim())),paidMonth:paid.value}});
        drafts.delete(key);
        // Avoid editing the stale version again while other drafts are still open.
        const saved={...r,id:who.value,period:period(i),year:String(year),paid:paid.value,
            version:String(Number(r?.version||0)+1),author:data.me,a:fields[0].value,b:fields[1].value,
            c:fields[2].value,d:fields[3].value};
        if(r) Object.assign(r,saved); else rows.push(saved);
        if(drafts.size){
            const [member,item]=drafts.keys().next().value.split(':');
            who.value=member;when.value=item;loadEditor();
            report(editor,'已保存。还有 '+drafts.size+' 项草稿待保存。');
            editor.addEventListener('close',()=>location.reload(),{once:true});
        }else location.reload();
    } catch(e) {report(editor,e.message);}
    finally{savingIncome=false;button.disabled=who.disabled=when.disabled=false;[...fields,paid].forEach(f=>f.readOnly=false);}
};
const header='项目,税前工资,到手工资,其他收入,单位缴公积金,税前收入,到手收入,奖金到账月'
async function download(){
 await library();
 const workbook=new ExcelJS.Workbook()
 workbook.calcProperties.fullCalcOnLoad=true
 const sheet=workbook.addWorksheet(year+'年个人收入',{views:[{state:'frozen',ySplit:2}]})
 sheet.addRow(['成员姓名',$('import-name').value.trim(),year+'年','蓝色为填写区，右侧两列自动计算'])
 sheet.mergeCells('D1:G1')
 sheet.addRow(header.split(','))
 sheet.getCell('H15').numFmt='@'
 for(let i=0;i<13;i++){
  const row=sheet.addRow([label(i+1)])
  const n=row.number
  row.getCell(6).value={formula:'IF(COUNT(B'+n+':E'+n+')=0,"",SUM(B'+n+',D'+n+',E'+n+'))'}
  row.getCell(7).value={formula:'IF(COUNT(B'+n+':E'+n+')=0,"",SUM(C'+n+',D'+n+',E'+n+'*2))'}
 }
 const totals=sheet.addRow(['年度合计'])
 for(const col of 'BCDEFG')sheet.getCell(col+'16').value={formula:'SUM('+col+'3:'+col+'15)'}
 sheet.mergeCells('A17:G17')
 sheet.getCell('A17').value='1 至 12 月填写 B 至 E 列，年终奖填 B、C 列和 H 列到账月 YYYY-MM。未录入的月份请整行留空。'
 for(let c=1;c<=8;c++)sheet.getColumn(c).width=c===5?21:18
 for(let n=1;n<=17;n++){
  const row=sheet.getRow(n)
  row.height=n===2?32:26
  for(let c=1;c<=8;c++){
   if(n===1&&c>4||n===17&&c>1)continue
   const cell=row.getCell(c)
   const input=n===15&&c===8||n===1&&c===2||n>=3&&n<=15&&c>=2&&c<=(n===15?3:5)
   const bg=n===2?'20364B':input?'EAF4FF':n===16?'F9E5CF':n===15&&[4,5].includes(c)?'DBDFE3':n%2?'F6F7F8':'FFFFFF'
   cell.fill={type:'pattern',pattern:'solid',fgColor:{argb:'FF'+bg}}
   cell.font={name:'微软雅黑',size:11,bold:n===2||n===16,color:{argb:n===2?'FFFFFFFF':input?'FF2056AB':'FF20364B'}}
   cell.alignment={vertical:'middle',horizontal:n===17||n===1&&c===4?'left':n>2&&c>1?'right':'center',indent:1}
   if(n>=3&&n<=16&&c>1&&c<8)cell.numFmt='#,##0.00'
  }
 }
 const data=await workbook.xlsx.writeBuffer()
 const a=document.createElement('a')
 a.href=URL.createObjectURL(new Blob([data],{type:'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'}))
 a.download=year+'年个人收入模板.xlsx'
 a.click()
 setTimeout(()=>URL.revokeObjectURL(a.href),10000)
}
let pending;
function library() {
    if (!pending) pending = new Promise((resolve,reject)=>{
        const script=document.createElement('script');
        script.src=data.lib;
        script.onload=resolve;
        script.onerror=()=>{pending=null;reject(Error('无法加载本地 Excel 组件，请刷新重试'));};
        document.head.append(script);
    });
    return pending;
}

// Check the archive before ExcelJS allocates its in-memory workbook. Enforce the
// actual aggregate inflate size too, independent of the sizes in the ZIP index.
async function checkZip(buffer) {
    const view=new DataView(buffer);
    const word=p=>view.getUint16(p,true), number=p=>view.getUint32(p,true);
    const end=view.byteLength-22;
    if(end<0 || number(end)!==0x06054b50 || word(end+10)>100) throw Error('工作簿无效或文件项过多');
    let pos=number(end+16), remaining=4*1024*1024;
    for(let i=0;i<word(end+10);i++){
        if(number(pos)!==0x02014b50) throw Error('工作簿目录损坏');
        const local=number(pos+42), size=number(pos+24), compressed=number(pos+20), method=word(pos+10);
        if(number(local)!==0x04034b50 || size>remaining || ![0,8].includes(method)) throw Error('工作簿过大或已加密');
        const start=local+30+word(local+26)+word(local+28);
        if(start+compressed>end) throw Error('工作簿数据不完整');
        let actual=compressed;
        if(method===8) {
            const stream=new Blob([buffer.slice(start,start+compressed)]).stream().pipeThrough(new DecompressionStream('deflate-raw'));
            const reader=stream.getReader();
            actual=0;
            while(true) {
                const chunk=await reader.read();
                if(chunk.done) break;
                actual+=chunk.value.length;
                if(actual>size){await reader.cancel();throw Error('工作簿解压超限');}
            }
        }
        if(actual!==size) throw Error('工作簿长度有误');
        remaining-=size;
        pos+=46+word(pos+28)+word(pos+30)+word(pos+32);
    }
    if(pos!==end) throw Error('工作簿目录有误');
}
async function spreadsheet(file) {
    const buffer=await file.arrayBuffer();
    await checkZip(buffer);
    await library();
    const workbook=new ExcelJS.Workbook();
    await workbook.xlsx.load(buffer);
    const sheet=workbook.worksheets[0];
    if(workbook.worksheets.length!==1 || sheet.rowCount>40 || sheet.columnCount>8 ||
        sheet.getCell('A2').text.trim()!=='项目') throw Error('请使用单人收入模板，第二行为项目表头');
    const lines=[];
    sheet.eachRow((row,n)=>{
        const values=[];
        for(let c=1;c<=(n===1?3:8);c++){
            const cell=row.getCell(c);
            if(cell.formula && (c>=6 || ['合计','年度合计'].includes(row.getCell(1).text.trim()))) values.push('');
            else if(cell.formula && cell.result==null) throw Error('请重新计算并保存 '+cell.address);
            else values.push(cell.text.trim().replace(/[\r\n\t]/g,' '));
        }
        lines[n-1]=values.join('\t');
    });
    return lines.join('\n');
}
const importer=$('income-importer'), area=$('income-text'), fileInput=$('income-file'), nameInput=$('import-name');
const review=$('import-review'), confirmBtn=$('income-confirm'), previewBtn=$('income-preview');
let token, revision=0;
function reset() {
    revision++;
    token=null;
    confirmBtn.hidden=true;
    report(importer);
    review.replaceChildren();
}
function columns(line) {
    const delimiter=line.includes('\t')?'\t':',';
    let quoted=false, value='';
    const result=[];
    for(let i=0;i<line.length;i++) {
        const c=line[i];
        if(c==='"'){
            if(quoted && line[i+1]==='"'){value+=c;i++;}
            else quoted=!quoted;
        } else if(!quoted && c===delimiter){result.push(value.trim());value='';}
        else value+=c;
    }
    if(quoted) throw Error('引号不完整');
    return [...result,value.trim()];
}
function parseBatch() {
    if(area.value.length>32768) throw Error('请只粘贴单人单年的收入');
    const records=[], errors=[], seen=new Set();
    let templateName;
    area.value.split(/\r\n?|\n/).forEach((line,index)=>{
        try{
            const [title,...cells]=columns(line);
            if(title==='成员姓名'){
                if(templateName!=null || cells[1] && ![String(year),year+'年'].includes(cells[1]))
                    throw Error('姓名行重复或年份不符');
                templateName=cells[0]||'';
                return;
            }
            if(!title && !cells.some(Boolean) || ['合计','年度合计'].includes(title) || title.startsWith('1 至 12 月填写')) return;
            if(title==='项目'){
                if(cells.slice(0,4).join(',')!==header.split(',').slice(1,5).join(',')) throw Error('工资表头或列顺序有误');
                return;
            }
            const i=title==='年终奖'?13:/^(0?[1-9]|1[0-2])月?$/.test(title)?parseInt(title,10):0;
            if(!i || cells.length>7 || (i!==13 && cells[6])) throw Error('月份或列数有误');
            const values=cells.map(v=>/^\d{1,3}(,\d{3})+(\.\d{1,2})?$/.test(v)?v.replaceAll(',',''):v);
            let source=values.slice(0,4);
            if(i===13){
                const old=values.slice(4,6);
                if(!source.some(Boolean)) source=old;
                else if(old.some(Boolean) && old.some((v,n)=>v && (!/^\d{1,16}(\.\d{1,2})?$/.test(v) || !source[n] || cents(v)!==cents(source[n]))))
                    throw Error('年终奖 B、C 和 F、G 金额冲突');
                if(source.some(Boolean) && (!source[0] || !source[1] || source.slice(2).some(v=>v && Number(v)!==0)))
                    throw Error('年终奖只填税前和到手两项');
            }
            if(!source.some(Boolean)){if(values[6]) throw Error('请填写奖金金额'); return;}
            if(seen.has(i)) throw Error(label(i)+'重复');
            if(i!==13 && period(i)>data.now) throw Error('不能录入未来工资');
            if(source.some(v=>v && !/^\d{1,16}(\.\d{1,2})?$/.test(v))) throw Error('请填写非负金额，最多两位小数');
            seen.add(i);
            records.push({...inputRow(i,source),paidMonth:values[6]||''});
        }catch(e){errors.push('第 '+(index+1)+' 行 · '+e.message);}
    });
    if(errors.length) throw Error(errors.join('；'));
    const name=nameInput.value.trim() || templateName;
    if(!name || templateName && templateName!==name) throw Error('请填写与模板一致的成员姓名');
    if(!records.length) throw Error('暂无有效收入行');
    return {year,name,rows:records};
}
$('import-income').onclick=()=>importer.showModal();
$('income-download').onclick=()=>download().catch(e=>report(importer,e.message));
nameInput.oninput=area.oninput=reset;
fileInput.onchange=async ()=>{
    const file=fileInput.files[0];
    reset();
    if(!file) return;
    area.value='';
    const key=revision;
    try{
        if(!/\.(xlsx|csv)$/i.test(file.name) || file.size>1024*1024) throw Error('请选择不超过 1 MB 的 XLSX 或 CSV 文件');
        const text=/\.xlsx$/i.test(file.name)?await spreadsheet(file):await file.text();
        if(key!==revision) return;
        area.value=text;
        await preview();
    }catch(e){if(key===revision) report(importer,e instanceof TypeError || e instanceof RangeError?'工作簿无效，请核对文件格式':e.message);}
};
async function preview() {
    reset();
    const key=revision;
    try{
        const plan=await post('/import/preview',parseBatch());
        if(key!==revision) return;
        const list=node('table','');
        const body=table(list,['项目','税前收入','到手收入','操作']);
        for(const r of plan.rows) tr(body,[label(r.item)+(r.item===13?' · '+(r.paidMonth||(r.overwrite?'保留原到账月':'到账月待补充')):''),fmt(cents(r.gross)),fmt(cents(r.net)),r.overwrite?'覆盖':'新增']);
        review.append(node('strong',plan.name+' · '+plan.year+' 年，共 '+plan.rows.length+' 项，覆盖 '+plan.rows.filter(r=>r.overwrite).length+' 项'),list);
        token=plan.token;
        confirmBtn.hidden=false;
    }catch(e){if(key===revision) report(importer,e.message);}
}
previewBtn.onclick=preview;
confirmBtn.onclick=async()=>{
    if(!token) return;
    confirmBtn.disabled=true;
    try{
        await post('/import/confirm',{token});
        location.reload();
    }catch(e){reset();report(importer,e.message);confirmBtn.disabled=false;}
};
})();
