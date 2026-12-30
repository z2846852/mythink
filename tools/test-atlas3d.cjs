const assert=require('node:assert'),fs=require('fs')
function assertVisibleBefore(markup, first, second) {
 const a=markup.indexOf(first),b=markup.indexOf(second)
 assert(a>=0, 'Missing first visible value: '+first)
 assert(b>=0, 'Missing second visible value: '+second)
 assert(a<b, 'Wrong reading order: '+first+' / '+second)
}
const noop=()=>{},ctx=new Proxy({measureText:t=>({width:t.length*12})},{get:(o,k)=>o[k]||noop})
const els={}
global.window=global;global.document={getElementById:id=>els[id]??={getContext:()=>ctx,style:{},focus:noop,value:"",getBoundingClientRect:()=>({width:390,height:400,left:0,top:0})}}
global.devicePixelRatio=2;global.requestAnimationFrame=()=>1;global.addEventListener=noop
eval(fs.readFileSync('app/src/main/assets/atlas3d.html','utf8').split('<script>')[1].split('</script>')[0]+ `
const freshFixture=raw=>{original=null;db=null;return receiveAtlas(raw)}
{
 const events=[{source:'human',status:'NO',reviewed_at:'2026-01-03',note:'<raw>'},{source:'human',status:'NO',reviewed_at:'2026-01-02'},{source:'human',status:'OK',reviewed_at:'2026-01-01'}]
 assert(!changePair({reviewHistory:events.slice(0,2)}))
 assert(!changePair({reviewHistory:[events[0],{...events[2],source:'legacy'}]}))
 assert(freshFixture(JSON.stringify({origin:'My Diary',nodes:[{id:'ch',title:'Example',kind:'CLAIM',reviewHistory:events,summary:'lead text',sources:[{quote:'test source'}]}]})))
 changeView();assert($('modal').innerHTML.includes('&#60;raw&#62;'));assert(!$('modal').innerHTML.includes('<raw>'))
 changePick(0);assert.equal(focus.id,'ch')
 assertVisibleBefore($('card').innerHTML,'lead text','备注与复核')
 assert($('card').innerHTML.includes('判断变化'))
 console.log('PASS human decision changes, repeated verdicts, source isolation, escaping and navigation')
}
{
 const a={date:'2024-01-01',label:'手记',quote:'我需要离线相册。'}
 const b={date:'2025-01-01',label:'手记',locator:'<x>',quote:'我不再需要离线相册。'}
 for(const bad of [{date:a.date},{date:'2025-02-30'},{label:'AI日记'},{quote:'我不需要在线相册'},{quote:'我不需要离线相册？'},{quote:'我需要离线相册'}])
  assert(!possibleChange({refs:[a,{...b,...bad}]}))
 assert(freshFixture(JSON.stringify({origin:'My Diary',nodes:[{id:'diff',title:'需求',sources:[b,a]}]})))
 changeView();assert($('modal').innerHTML.includes('可能变化'));assert(!$('modal').innerHTML.includes('<x>'))
 assert(!changePair(db.nodes[0]));changePick(0);assert.equal(focus.id,'diff')
 console.log('PASS unconfirmed change detection, date, polarity, scope and source checks')
}
// Phone-only life lens exercises actual UI entry, facet drill-down, source and return.
{
 const h='local-life:v1:facet-money',r='local-life:v1:passage-x',f='local-life:v1:forecast'
 assert(freshFixture(JSON.stringify({origin:'My Diary',nodes:[
 {id:h,title:'财务',kind:'TOPIC',lifeHub:'财务'},
 {id:r,title:'fixture old entry',kind:'RECORD',lifeFacet:'财务',lifePhase:'过去',lifeDate:'2025-01-01',sources:[{label:'合成原文',quote:'PAST_FIXTURE'}]},
 {id:f,title:'fixture forecast',kind:'RECORD',lifeFacet:'财务',lifePhase:'将来',lifeDate:'2027-01-01',sources:[{label:'合成计划',quote:'FUTURE_FIXTURE'}]}],edges:[[r,h,'归类'],[f,h,'归类']]})))
 assert.equal(mode,1);assert.equal(visible.length,1);assert($('top').innerHTML.includes('我的生活'))
 select(0);assert($('card').innerHTML.includes('按时间查看 2'))
 lifeLens('财务','将来');assert($('modal').innerHTML.includes('fixture forecast'));assert(!$('modal').innerHTML.includes('fixture old entry'))
 lifePick(2);assert.equal(focus.id,f);assert.equal(mode,0);evidence();assert($('modal').innerHTML.includes('FUTURE_FIXTURE'));closeModal()
 back();assert.equal(mode,1);assert.equal(focus.id,h);assert.equal(modalContext.kind,'life');assert.equal(modalContext.phase,'将来')
 yaw=.38;k=1.4;const bookmark=JSON.stringify(lifePlace());closeModal();reset();restoreLifePlace(bookmark)
 assert.equal(modalContext.phase,'将来');assert.equal(focus.id,h);assert.equal(yaw,.38);assert.equal(k,1.4)
 closeModal()
 console.log('PASS phone life lens: default graph hides line items; temporal drill, original, exact return and native-ledger bookmark')
}
{
 const data={origin:'My Diary',nodes:[{id:'ledger:fixture',title:'旧标题',summary:'旧摘要',kind:'RECORD',lifeFacet:'财务',
  sources:[{label:'原来源',quote:'OLD_SNAPSHOT'}],lifeLedger:{title:'本机修订',summary:'本机依据',sources:[{label:'本机账本',quote:'NEW_LOCAL_NOTE'}]}}]}
 assert(freshFixture(JSON.stringify(data)));lifePick(0);assert.equal(focus.title,'本机修订');assert.equal(focus.summary,'本机依据')
 assert($('card').innerHTML.includes('旧摘要'));evidence()
 assertVisibleBefore($('modal').innerHTML,'NEW_LOCAL_NOTE','OLD_SNAPSHOT');closeModal()
 console.log('PASS same ledger ID: current local first, old source distinct, LAN ignores phone revision')
}
assert(freshFixture(JSON.stringify({origin:'本机',nodes:[{id:'a',title:'<img src=x>',topic:'test'}]})))
toggleDemo()
for(let i of [1,0,2,3,4]){
 switchTo(i);draw();console.log($('top').innerHTML.slice(0,55))
 if(i===0){assert.equal(visible.length,20508);onlyBad=true;refresh();draw();assert(visible.every(n=>n.bad))}
 if(i<4){select(0);draw();back();draw()}
}
assert($('tree').innerHTML.includes('个提交'));expanded=true;timeline();review(1)
search();$('q').value='DFX';results();jump(0);draw();assert(focus.title==='DFX');evidence()
toggleDemo();assert(db===original);select(0);draw();assert(!$('card').innerHTML.includes('<img'))
assert(freshFixture(JSON.stringify({origin:'My Diary',nodes:[
 {id:'a',kind:'CLAIM',title:'one',reviewRequired:true,status:'冲突',reviewStatus:'OK',sources:[{date:'2025-04-12',quote:'first'},{date:'2025-04-13',quote:'second'}]},
 {id:'b',kind:'RECORD',title:'two',sources:[{date:'2024-02-02'}]}],edges:[['a','b','source']]})))
select(0)
assert($('card').innerHTML.includes('markReview('))
assert($('card').innerHTML.includes('first')&&$('card').innerHTML.includes('second'))
assert($('card').innerHTML.includes('noteBody'))
const clickAction=(id,label)=>{
 const markup=$(id).innerHTML.split('</button>').find(s=>s.endsWith('>'+label))
 const action=markup.split('onclick="')[1].split('"')[0].replaceAll('&#34;','"')
 eval(action)
}
global.location={href:''}
$('noteBody').value='one <note>'
clickAction('card','保存备注');assert(location.href.endsWith('id=a&inline=1'))
assert.equal(window.getNote('a'),'one <note>')
window.finishNote('a',false);assert($('card').innerHTML.includes('one &#60;note&#62;'))
clickAction('card','保存备注');window.finishNote('a',true)
window.noteRows([{id:'a',state:'待同步',pending:true,text:'<note>'}])
assert(!pulse(focus));assert($('card').innerHTML.includes('待同步'));assert(!$('card').innerHTML.includes('<note>'))
window.noteRows([])
clickAction('filters','冲突 1')
assert(!$('top').innerHTML.includes('待确认'))
assert(!pulse({reviewRequired:true,kind:'CLAIM'}))
assert(!pulse({status:'待核实',kind:'CLAIM'}))
assert(pulse({status:'冲突',reviewStatus:'OK'}))
assert(pulse({status:'冲突',reviewStatus:'NO'}))
assert(pulse({status:'冲突',reviewStatus:'OK',reviewedAt:'2025-01-01',conflictAt:'2025-02-02'}))
assert.equal(reviewState({reviewRequired:true}), '')
queueList();assert($('modal').innerHTML.includes('冲突 · one'))
assert.equal(tint(db.nodes[0]),'#ff545f')
// Explicit state colours: suspected expiry is red, human-confirmed expiry
// and annotated conflict grey. A new conflict always deserves a new review.
for(const status of ['过期','疑似过期']){
 assert.equal(reviewState({status}),'EXPIRED')
 assert.equal(tint({status}),'#ff545f')
 assert.equal(tint({status,reviewStatus:'NO'}),'#aab3c0')
}
assert.equal(tint({status:'已说明',col:'#123456'}),'#aab3c0')
assert.equal(tint({status:'冲突',pending:true}),'#aab3c0')
assert.equal(tint({status:'冲突',reviewStatus:'NO'}),'#ff545f')
assert.equal(tint({status:'新事实',reviewStatus:'OK'}),'#45e69d')
assert.equal(tint({status:'正常',col:'#123456'}),'#123456')

assert.equal(chronology(db.nodes[0]).length,3)
switchTo(4);assert($('tree').innerHTML.includes('2025-04-12'))
openRecord(1);assert.equal(focus.id,'b')
assert(freshFixture(JSON.stringify({origin:'My Diary',nodes:[{id:'c',kind:'CLAIM',title:'ordinary'}]})))
select(0);clickAction('card','建立或查看行动');assert.equal(location.href,'atlas-action://node?id=c&do=draft');assert.equal(focus.id,'c')
clickAction('card','查看归档结果');assert.equal(location.href,'atlas-action://node?id=c&do=result');assert.equal(focus.id,'c')
clickAction('card','确认');assert(location.href.endsWith('decision=OK'))
window.finishNote('c',true)
$('noteBody').value='修正原因 <sample>'
clickAction('card','过期');assert(location.href.endsWith('decision=NO'))
assert.equal(window.getNote('c'),'修正原因 <sample>')
window.finishNote('c',false);assert($('card').innerHTML.includes('修正原因 &#60;sample&#62;'))
for(const [label,decision] of [['否认','DENIED'],['归属错误','MISATTRIBUTED'],['证据不足','UNVERIFIED']]){
 clickAction('card',label);assert(location.href.endsWith('decision='+decision));window.finishNote('c',true)
 assert.equal(tint({reviewStatus:decision}),'#aab3c0')
}
const history=[{event_id:'test2',node_id:'c',status:'DENIED',reviewed_at:'2025-03-02T00:00:00Z',source:'human',pending:true,note:'<unsafe>'},{event_id:'test1',node_id:'c',status:'NO',reviewed_at:'2025-03-01T00:00:00Z',source:'legacy',note:''}]
assert(receiveAtlas(JSON.stringify({origin:'My Diary',nodes:[{id:'c',title:'ordinary',kind:'CLAIM',reviewStatus:'DENIED',reviewedAt:history[0].reviewed_at,reviewHistory:history,reviewSource:'human',reviewPending:true}]})))
assert.equal(focus.id,'c');assert($('card').innerHTML.includes('人工复核历史 2 条')&&$('card').innerHTML.includes('待同步')&&$('card').innerHTML.includes('&#60;unsafe&#62;'));assert(!$('card').innerHTML.includes('<unsafe>'))
assert(!pulse({status:'冲突',conflictAt:'2025-03-01',reviewedAt:'2025-03-02',reviewSource:'human',reviewStatus:'DENIED'}))
assert(pulse({status:'冲突',conflictAt:'2025-03-03',reviewedAt:'2025-03-02',reviewSource:'human',reviewStatus:'DENIED'}))
for(const state of ['OK','NO','DENIED','MISATTRIBUTED','UNVERIFIED']){
 const reviewed={status:'冲突',conflictAt:'2025-03-01',reviewedAt:'2025-03-02',reviewSource:'human',reviewStatus:state}
 assert(!pulse(reviewed));assert.equal(tint(reviewed),'#aab3c0','人工确认不得冒充已解决来源冲突')
 const newConflict={...reviewed,conflictAt:'2025-03-03'}
 assert(pulse(newConflict));assert.equal(tint(newConflict),'#ff545f')
 }

assert(pulse({status:'冲突',conflictAt:'2025-03-01',reviewedAt:'2025-03-02',reviewSource:'legacy',reviewStatus:'NO'}))

assert(!receiveAtlas('{"nodes":[{}]}'))
assert(freshFixture(JSON.stringify({origin:'My Diary',nodes:[
 {id:'expired',kind:'CLAIM',title:'confirmed expiry',status:'疑似过期',reviewStatus:'NO',domains:['one','two']},
 {id:'suspect',kind:'CLAIM',title:'suspected expiry',status:'疑似过期'},
 {id:'noted',kind:'CLAIM',title:'noted dispute',status:'已说明'}]})))
select(0);assert(tint(focus)==='#aab3c0'&&$('card').innerHTML.includes('已确认过期'))
select(1);assert(tint(focus)==='#ff545f'&&$('card').innerHTML.includes('过期待确认'))
select(2);assert(tint(focus)==='#aab3c0'&&$('card').innerHTML.includes('已备注 · 待复核'))

assert(freshFixture(JSON.stringify({origin:'My Diary',nodes:[
 {id:'x',title:'Dream',topic:'A',kind:'CLAIM'},
 {id:'y',title:'Garden',topic:'B',kind:'CLAIM'},
 {id:'z',title:'Cloud',topic:'C',kind:'CLAIM'}],edges:[['y','z','link']]})))
for(const view of [0,1,2]){
 switchTo(view);k=.76;yaw=.27;pitch=-.18;draw()
 const coords=()=>visible.map(n=>[n.px,n.py])
 const before=coords(),base=all[0].r
 const alpha=[],lines=[]
 ctx.lineTo=(x,y)=>lines.push([x,y])
 ctx.fill=()=>alpha.push(ctx.globalAlpha)
 select(0);draw()
 assert.equal(focus,all[0]);assert.deepEqual(coords(),before)
 assert.equal(lines.length,links.length);assert(alpha.includes(.5)&&alpha.includes(1))
 assert(focus.r>base);assert.equal(labelHits[0].n,focus)
 select(1);draw();back();draw();assert.equal(focus,all[0])
 assert.deepEqual(coords(),before)
 select(0);assert(!focus);back()
 assert.deepEqual([mode,k,yaw,pitch],[view,.76,.27,-.18])
}

assert(freshFixture(JSON.stringify({origin:'My Diary',nodes:['a','b','c','d'].map((id,i)=>({id,title:id,topic:id,kind:'CLAIM'})),edges:[['a','b','x'],['c','b','y'],['c','d','z']]})))
let strokes=[],alphas={},words={},at
ctx.moveTo=(x,y)=>at=x
ctx.lineTo=(x,y)=>strokes.push([at,x,ctx.globalAlpha])
ctx.arc=(x,y)=>at=x
ctx.fill=()=>alphas[at]=ctx.globalAlpha
ctx.fillText=(s,x,y)=>words[s]=ctx.globalAlpha
canvas.setPointerCapture=()=>{}
function tapPoint(n){
 const e={pointerId:1,clientX:n.px,clientY:n.py}
 canvas.onpointerdown(e);canvas.onpointerup(e);draw()
}
const [a,b,c,d]=all
all.forEach((n,i)=>{n.x=(i-1.5)*.42;n.y=0;n.z=0;n.big=false})
draw();strokes=[];tapPoint(b)
assert.equal(focus,b);assert.deepEqual([...nearby],[a,c])
assert.deepEqual(strokes.map(s=>s[2]),[.5,1,1])
assert.equal(alphas[d.px],.5);assert.equal(alphas[a.px],1)
assert.equal(words.d,.5);assert.equal(words.c,1)
assert(b.r>a.r);assert.equal(labelHits[0].n,b)
strokes=[];tapPoint(c);assert.equal(focus,c);assert.deepEqual([...nearby],[b,d])
assert.equal(alphas[a.px],.5);assert.equal(alphas[d.px],1)
assert.equal(words.a,.5);assert.equal(words.d,1)
assert.deepEqual(strokes.map(s=>s[2]),[.5,1,1])
tapPoint(c);assert(!focus);assert.equal(alphas[a.px],1);assert.equal(words.a,1)

tapPoint(b)
const target=labelHits.find(box=>box.n===c)
assert(target)
d.px=target.x;d.py=target.y-5
tapPoint(d)
assert.equal(focus,c,'A lit label must win over a background point')

// AI review status is independent from source flag and human history.
const aiRows=[{event_id:'a2',node_id:'exp',status:'FALSE_POSITIVE',reviewed_at:'2026-01-02T00:00:00Z',model:'synthetic <model>',basis:'independent check',graph_sha:'a'.repeat(40),evidence_fingerprint:'b'.repeat(64),evidence:[{locator:'fixture',quote:'<evidence>'}]},{event_id:'a1',node_id:'exp',status:'UNRESOLVED',reviewed_at:'2026-01-01T00:00:00Z',model:'older fixture',basis:'historical outcome',graph_sha:'a'.repeat(40),evidence_fingerprint:'b'.repeat(64),evidence:[{locator:'fixture',quote:'old'}]}]
assert(freshFixture(JSON.stringify({origin:'My Diary',nodes:[
{id:'exp',title:'false alarm',kind:'CLAIM',topic:'One',status:'疑似过期',aiReviewState:'FALSE_POSITIVE',aiReviewCount:2,aiReviewHistory:aiRows},
{id:'fresh',title:'unreviewed conflict',kind:'CLAIM',topic:'One',status:'冲突',aiReviewState:'UNREVIEWED'},
{id:'stale',title:'changed source',kind:'CLAIM',topic:'Two',aiReviewState:'STALE',aiReviewCount:1,aiReviewStaleReason:'EVIDENCE'},
{id:'human',title:'human revision',kind:'CLAIM',topic:'Two',reviewStatus:'NO',aiReviewState:'STALE',aiReviewCount:1,aiReviewStaleReason:'HUMAN'},
{id:'verified',title:'verified clue',kind:'CLAIM',topic:'One',status:'疑似过期',aiReviewState:'VERIFIED',aiReviewCount:1},
{id:'ordinary',title:'ordinary',kind:'CLAIM',topic:'Two',aiReviewState:'UNREVIEWED'},
{id:'live',title:'still conflict',kind:'CLAIM',topic:'Two',aiReviewState:'UNRESOLVED',aiReviewCount:1}
],edges:[]})))
const stats=aiStats(db.nodes)
assert.deepEqual(stats,{PENDING:4,UNREVIEWED:1,VERIFIED:1,FALSE_POSITIVE:1,UNRESOLVED:1,STALE:2,HISTORY:6})
assert.equal(tint(all[0]),all[0].domainCol)
assert(pulse(all[1])&&pulse(all[2])&&!pulse(all[3])&&pulse(all[6]))
assert.equal(tint(all[3]),'#aab3c0')
select(0)
assert($('card').innerHTML.includes('原始线索：疑似过期')&&$('card').innerHTML.includes('AI独立复核：误报'))
assert($('card').innerHTML.includes('synthetic &#60;model&#62;')&&$('card').innerHTML.includes('&#60;evidence&#62;')&&!$('card').innerHTML.includes('<evidence>'))
assert($('card').innerHTML.includes('AI 复核历史 2 笔'))
all[0].pending=true
assert.equal(aiState(all[0]),'FALSE_POSITIVE');assert.equal(tint(all[0]),all[0].domainCol)
all[0].pending=false
setAiFilter('PENDING');assert.deepEqual(visible.map(n=>n.id).sort(),['fresh','human','live','stale'])
reviewFilters();assert($('modal').innerHTML.includes('原始线索')&&$('modal').innerHTML.includes('本人决定')&&$('modal').innerHTML.includes('AI历史 6 笔'))
changeReviewFilter('human','NO');assert.deepEqual(visible.map(n=>n.id),['human'])
changeReviewFilter('raw','普通知识');assert.deepEqual(visible.map(n=>n.id),['human'])
clearFilters();closeModal();assert.equal(visible.length,7)

// Native flush -> receiveAtlas is a passive replacement, never a tab/filter action.
const navFixture={origin:'My Diary',nodes:[
 {id:'r1',title:'review first',kind:'CLAIM',topic:'keep',status:'疑似过期'},
 {id:'r2',title:'review second',kind:'CLAIM',topic:'keep',status:'冲突'},
 {id:'r3',title:'review third',kind:'CLAIM',topic:'keep',status:'待核实'},
 {id:'other',title:'outside search target',kind:'CLAIM',topic:'outside'},
 {id:'record',title:'original text',kind:'RECORD',topic:'keep',sources:[{date:'2025-01-01',quote:'text'}]}
],edges:[['r1','r2','related'],['r2','r3','related'],['r3','record','evidence']]}
const syncFixture=()=>assert(receiveAtlas(JSON.stringify(navFixture)))
assert(freshFixture(JSON.stringify(navFixture)))
assert(!window.focusKnowledge('missing'))
assert(window.focusKnowledge('record'));assert.equal(focus.id,'record');assert.equal(mode,0)
back();assert.equal(mode,1)
clickAction('filters','AI待复核 3')
choose(groups.indexOf('keep'))
select(all.findIndex(n=>n.id==='r1'))
yaw=.42;pitch=.2;k=2;page=24;$('card').scrollTop=42;$('filters').scrollLeft=17
$('noteBody').value='temporary draft';rememberNote('temporary draft')
clickAction('card','确认');assert(location.href.endsWith('decision=OK'));window.finishNote('r1',true);assert.equal($('card').scrollTop,42)
Object.assign(navFixture.nodes[0],{reviewStatus:'OK',reviewPending:true})
syncFixture()
assert.equal(aiFilter,'PENDING');assert.equal(filter,'keep');assert.deepEqual(visible.map(n=>n.id),['r1','r2','r3'])
assert.equal(focus.id,'r1');assert.deepEqual([yaw,pitch,k],[.42,.2,2]);assert.equal(page,24);assert.equal($('card').scrollTop,42);assert.equal($('filters').scrollLeft,17)
assert.equal(focus,all.find(n=>n.id==='r1'));assert(nearby.has(all.find(n=>n.id==='r2')))
clickAction('card','下一条');assert.equal(focus.id,'r2');back();assert.equal(focus.id,'r1')
// Once a genuine AI result removes the first item it must not stay in the queue.
Object.assign(navFixture.nodes[0],{aiReviewState:'VERIFIED',aiReviewCount:1,reviewPending:false})
syncFixture();assert.equal(focus.id,'r2');assert.deepEqual(visible.map(n=>n.id),['r2','r3'])
assert.deepEqual([yaw,pitch,k],[.42,.2,2]);assert.equal(aiFilter,'PENDING')
clickAction('card','否认');window.finishNote('r2',true)
Object.assign(navFixture.nodes[1],{reviewStatus:'DENIED',reviewPending:true})
syncFixture();assert.equal(focus.id,'r2');assert.equal(aiFilter,'PENDING')
Object.assign(navFixture.nodes[1],{aiReviewState:'FALSE_POSITIVE',aiReviewCount:1,reviewPending:false})
syncFixture();assert.equal(focus.id,'r3');assert.deepEqual(visible.map(n=>n.id),['r3'])
Object.assign(navFixture.nodes[2],{aiReviewState:'VERIFIED',aiReviewCount:1})
syncFixture();assert.equal(visible.length,0);assert(!focus);assert.equal(aiFilter,'PENDING');assert.equal(filter,'keep');assert.deepEqual([yaw,pitch,k],[.42,.2,2])
assert($('card').innerHTML.includes('暂无匹配'))
// A newly pending node appears without reopening the entire graph.
navFixture.nodes[2].aiReviewState='STALE';navFixture.nodes[2].aiReviewStaleReason='EVIDENCE';syncFixture()
assert.deepEqual(visible.map(n=>n.id),['r3']);assert.equal(aiFilter,'PENDING')
select(all.findIndex(n=>n.id==='r3'))
// Search refresh keeps query, scope and new object references; outside jump is reversible.
search();$('q').value='outside search';results();$('modal').scrollTop=29
navFixture.nodes.reverse();syncFixture();assert.equal($('q').value,'outside search')
assert.equal(matches[0].id,'other');assert.equal(matches[0],db.nodes.find(n=>n.id==='other'))
assert.equal($('modal').scrollTop,29);assert.equal(aiFilter,'PENDING')
jump(0);assert.equal(focus.id,'other');assert.equal(aiFilter,'')
back();assert.equal(focus.id,'r3');assert.equal(aiFilter,'PENDING');assert.equal(filter,'keep')
assert.equal($('q').value,'outside search');assert.equal($('modal').hidden,false)
closeModal()
// Explicit page switches save each tab's own state. A passive refresh in a
// synthetic summary view keeps the bucket and its camera, not knowledge mode.
switchTo(2);select(all.findIndex(n=>n.title==='keep'));yaw=.6;pitch=-.2;k=3
syncFixture();assert.equal(mode,2);assert.equal(focus.title,'keep');assert.deepEqual([yaw,pitch,k],[.6,-.2,3])
switchTo(1);assert.equal(focus.id,'r3');assert.equal(aiFilter,'PENDING');assert.deepEqual([yaw,pitch,k],[.42,.2,2])
switchTo(4);expanded=true;$('tree').scrollTop=44;$('tree').scrollLeft=12
syncFixture();assert.equal(mode,4);assert(expanded);assert.equal($('tree').scrollTop,44);assert.equal($('tree').scrollLeft,12)
switchTo(1);assert.equal(aiFilter,'PENDING')
// A background refresh while demo is shown must not leave demo.
toggleDemo();const demoOrigin=db.origin;switchTo(3);yaw=.33;syncFixture()
assert.equal(db.origin,demoOrigin);assert.equal(mode,3);assert.equal(yaw,.33)
toggleDemo();assert.equal(aiFilter,'PENDING');assert.equal(focus.id,'r3')
// Domain/raw/human/AI filters combine, and an explicit filter change doesn't reset camera.
rawFilter='待核实';humanFilter='NONE';refresh();assert.equal(focus.id,'r3');assert.equal(k,2)
syncFixture();assert.deepEqual([rawFilter,humanFilter,aiFilter,filter],['待核实','NONE','PENDING','keep'])
navFixture.nodes.find(n=>n.id==='r3').reviewStatus='OK';syncFixture()
assert.equal(visible.length,0);assert.equal(humanFilter,'NONE');assert.equal(aiFilter,'PENDING')
clearFilters();assert.equal(visible.length,4);assert.equal(filter,'');assert.equal(aiFilter,'');assert.equal(k,2)
// A raw note-queue update that empties its scope remains a zero-result scope.
pendingOnly=true;window.noteRows([{id:'r2',state:'待处理',pending:true,text:'note'}])
assert.deepEqual(visible.map(n=>n.id),['r2']);select(all.findIndex(n=>n.id==='r2'))
window.noteRows([]);assert(pendingOnly);assert.equal(visible.length,0);assert(!focus)
clearFilters()
const staleHuman={id:'real',title:'Fixture',reviewStatus:'OK',reviewedAt:'2026-12-01T00:00:00Z',status:'疑似过期',humanReviewStale:true}
freshFixture(JSON.stringify({origin:'My Diary',nodes:[staleHuman]}))
assert.equal(reviewState(all[0]),'EXPIRED');assert.equal(tint(all[0]),'#ff545f')
changeReviewFilter('human','RECHECK');assert.equal(visible.length,1);closeModal();focusNode(all[0]);assert($('card').innerHTML.includes('待人工复核'))
const independent=aiState(all[0]);assert.equal(independent,'UNREVIEWED')
receiveAtlas(JSON.stringify({origin:'My Diary',nodes:[{...staleHuman,reviewStatus:'NO',humanReviewStale:false}]}))
assert.equal(visible.length,0);assert.equal(humanFilter,'RECHECK');clearFilters();assert.equal(reviewState(all[0]),'NO')
console.log('Review navigation regressions PASS: continuous review, sync, stale selection, search, tabs, demo and empty filtered queue')

// 星图按主域计数。原文、主题也占一个点，但不能进入知识点的复核队列。
{
 const primary='<A>',secondary='B'
 const dispute={id:'sky-a',title:'<row>',kind:'CLAIM',domains:[primary,secondary,primary],
  status:'冲突',conflictAt:'2025-04-01T00:00:00Z',sources:[{quote:'<quote>'}]}
 const fixture={origin:'My Diary',nodes:[
  dispute,
  {id:'sky-r',title:'record',topic:primary,kind:'RECORD',status:'冲突'},
  {id:'sky-t',title:'topic',topic:primary,kind:'TOPIC',status:'疑似过期'},
  {id:'sky-e',title:'suspected',topic:primary,kind:'CLAIM',status:'疑似过期'},
  {id:'sky-o',title:'old',topic:primary,kind:'CLAIM',status:'过期',reviewStatus:'NO'},
  {id:'sky-f',title:'false alarm',topic:primary,kind:'CLAIM',status:'冲突',aiReviewState:'FALSE_POSITIVE',aiReviewCount:1},
  {id:'sky-q',title:'open question',topic:primary,kind:'CLAIM',status:'待核实'},
  {id:'sky-s',title:'changed',topic:secondary,kind:'CLAIM',aiReviewState:'STALE',aiReviewCount:1,aiReviewStaleReason:'EVIDENCE'},
  {id:'sky-h',title:'human edit',topic:secondary,kind:'CLAIM',aiReviewState:'STALE',aiReviewCount:1,aiReviewStaleReason:'HUMAN'},
  {id:'sky-u',title:'AI dispute',topic:secondary,kind:'CLAIM',aiReviewState:'UNRESOLVED',aiReviewCount:1}
 ]}
 const syncSky=()=>assert(receiveAtlas(JSON.stringify(fixture)))
 const counts=nodes=>{
  const {all,conflict,expired,old,check}=skyCounts(nodes)
  return [all,conflict,expired,old,check]
 }
 assert(freshFixture(JSON.stringify(fixture)))
 switchTo(5);assert.equal(mode,5)
 const disks=skyGroups(db.nodes)
 assert.deepEqual(disks.map(g=>[g.name,g.nodes.length]),[[primary,7],[secondary,3]])
 assert.equal(new Set(disks.flatMap(g=>g.nodes.map(n=>n.id))).size,db.nodes.length)
 assert.deepEqual(counts(db.nodes),[10,2,1,1,2])
 assert.deepEqual(counts(disks[0].nodes),[7,1,1,1,1])
 assert($('sky').innerHTML.includes(esc(primary))&&!$('sky').innerHTML.includes(primary))
 skyOpen(primary);skyFilter('conflict')
 assert.deepEqual(skyRows().map(n=>n.id),[dispute.id])
 assert($('sky').innerHTML.includes(esc(dispute.title))&&!$('sky').innerHTML.includes(dispute.title))
 skyPick(skyRows()[0].i)
 assert.equal(mode,5);assert.equal(focus.id,dispute.id)
 assert($('card').innerHTML.includes(esc('<quote>'))&&!$('card').innerHTML.includes('<quote>'))
 $('noteBody').value='example <draft>'
 clickAction('card','保存备注');assert.equal(location.href,'atlas-note://node?id=sky-a&inline=1')
 assert.equal(window.getNote(dispute.id),'example <draft>');window.finishNote(dispute.id,true)
 back();assert(!focus);assert.deepEqual([mode,sky.domain,sky.filter],[5,primary,'conflict'])
 // 刷新后第二个领域变为最大，节点下标也改变。仍按原领域和稳定 ID 打开。
 fixture.nodes.reverse()
 for(let i=0;i<5;i++)fixture.nodes.push({id:'sky-extra'+i,title:'extra',topic:secondary,kind:'CLAIM'})
 syncSky();assert.equal(skyGroups(db.nodes)[0].name,secondary)
 assert.deepEqual([mode,sky.domain,sky.filter],[5,primary,'conflict'])
 assert.deepEqual(skyRows().map(n=>n.id),[dispute.id])
 skyPick(skyRows()[0].i);assert.equal(focus,db.nodes.find(n=>n.id===dispute.id))
 $('noteBody').value='review'
 clickAction('card','确认');assert.equal(location.href,'atlas-review://node?id=sky-a&decision=OK')
 assert.equal(window.getNote(dispute.id),'review');window.finishNote(dispute.id,true)
 Object.assign(dispute,{reviewStatus:'OK',reviewSource:'human',reviewedAt:'2025-04-02T00:00:00Z'})
 syncSky()
 assert.deepEqual([mode,sky.domain,sky.filter],[5,primary,'conflict'])
 assert.equal(skyRows().length,0);assert.equal(counts(db.nodes)[1],1)
 // 新证据使人工判断失效，同一条重新进入原领域的空队列，保留历史决定。
 dispute.humanReviewStale=true;dispute.conflictAt='2025-04-03T00:00:00Z';syncSky()
 assert.deepEqual(skyRows().map(n=>n.id),[dispute.id])
 assert.equal(skyRows()[0].reviewStatus,'OK')
 assert.deepEqual(counts(db.nodes),[15,2,1,1,3])
 // 缺少冲突日期时，只有与当前证据绑定的本人判断可使来源冲突退出队列。
 const undated={...dispute,conflictAt:'',humanReviewStale:false}
 assert(activeConflict(undated))
 undated.reviewHistory=[{source:'human',evidence_fingerprint:'c'.repeat(64)}]
 assert(!activeConflict(undated))
 assert(activeConflict({...undated,humanReviewStale:true}))
 assert(activeConflict({...undated,aiReviewCount:1,aiReviewState:'UNRESOLVED'}))
 assert(window.skyBack());assert(!focus)
 assert.equal(skyPoints.length,1)
 const p=skyPoints[0]
 $('skyZoom').onclick({clientX:p.x,clientY:p.y})
 assert.equal(focus.id,dispute.id)
 assert(window.skyBack());assert(!focus)
 $('sky').scrollTop=58
 switchTo(1);switchTo(5)
 assert.equal($('sky').scrollTop,58)
 assert.equal(sky.domain,primary)
 assert(window.skyBack());assert(!sky.list)
 assert(!window.skyBack())
 skyFilter('conflict')
 assert.equal(skyRows().length,2)
 switchTo(0);assert($('sky').hidden)
 assert.equal($('filters').style.display,'flex')
 toggleDemo();switchTo(5)
 assert.equal(skyCounts(db.nodes).all,20508)
 assert.equal(skyIndex.reduce((sum,g)=>sum+g.nodes.length,0),20508)
 assert.equal(skyCounts(db.nodes).conflict,0)
}
console.log('Sky regressions PASS: domain counts, escaping, note and review, sync order and evidence changes')
// Independent QA06: a counter, its button, the rows and the globe are the same question.
{
 const outcomes=[]
 const check=(name,fn)=>{try{fn();console.log('PASS',name)}catch(e){outcomes.push(name+': '+e.message);console.error('FAIL',outcomes.at(-1))}}
 const fixture={origin:'My Diary',nodes:[
  {id:'a-issue',kind:'CLAIM',topic:'A',title:'InScopeIssue',status:'冲突'},
  {id:'a-false',kind:'CLAIM',topic:'A',title:'TaggedFalse',status:'冲突',aiReviewState:'FALSE_POSITIVE',aiReviewCount:1},
  {id:'b-issue',kind:'CLAIM',topic:'B',title:'ForeignIssue',status:'冲突'},
  {id:'a-record',kind:'RECORD',topic:'A',title:'NonReviewable',status:'冲突'},
  {id:'a-topic',kind:'TOPIC',topic:'A',title:'TopicWithoutClaim',status:'冲突'}
 ]}
 const mount=()=>{window.noteRows([]);assert(freshFixture(JSON.stringify(fixture)));switchTo(1);clearFilters();closeModal()}
 check('scoped conflicts: header, button, queue and primary-domain globe agree',()=>{
  mount()
  for(const flip of [false,true]){
   if(flip){fixture.nodes.reverse();assert(receiveAtlas(JSON.stringify(fixture)));switchTo(1)}
   filter='A';refresh()
   assert($('top').innerHTML.includes('冲突 1'),'header must report one reviewable A conflict')
   assert($('filters').innerHTML.includes('>冲突 1</button>'),'filter button must report one conflict')
   queueList();const list=$('modal').innerHTML
   assert(list.includes('InScopeIssue')&&!['ForeignIssue','TaggedFalse','NonReviewable','TopicWithoutClaim'].some(x=>list.includes(x)),'conflict queue contains other domain or non-reviewable records')
   closeModal();switchTo(5);skyOpen('A');skyFilter('conflict');assert.deepEqual(skyRows().map(n=>n.id),['a-issue'])
   skyPick(skyRows()[0].i);assert.equal(focus.id,'a-issue');back();assert.deepEqual([sky.domain,sky.filter],['A','conflict'])
  }
 })
 check('private note pending, synced, missing: no invented AI status or color',()=>{
  mount()
  for(const stage of ['pending','synced','absent']){
   const note={id:'a-false',text:'synthetic only',date:'2026-09-01T00:00:00Z',state:stage,pending:stage==='pending'}
   window.noteRows(stage==='absent'?[]:[note])
   const n=db.nodes.find(n=>n.id==='a-false')
   assert.equal(aiState(n),'FALSE_POSITIVE',stage+': a note is not an AI review')
   assert.equal(tint(n),n.domainCol||n.col,stage+': false-positive retains domain color')
   assert(!pulse(n)&&!skyMatch(n,'conflict')&&!skyMatch(n,'check')&&!skyMatch(n,'noted'))
  }
 })
 check('noted unresolved vs new evidence vs expired: visibly different, provenance retained',()=>{
  mount();const n=()=>db.nodes.find(n=>n.id==='a-issue')
  window.noteRows([{id:'a-issue',text:'synthetic scope note',date:'2026-09-01T00:00:00Z',state:'已同步',pending:false}])
  assert(skyMatch(n(),'noted')&&skyMatch(n(),'conflict'),'noted does not mean resolved')
  assert.equal(tint(n()),'#aab3c0');assert(!pulse(n()))
  for(const reason of ['EVIDENCE','BOTH']){
   Object.assign(n(),{aiReviewState:'STALE',aiReviewStaleReason:reason,aiReviewCount:1})
   assert(!skyMatch(n(),'noted')&&skyMatch(n(),'check')&&pulse(n()),reason+' must re-alert against an older note')
   assert.equal(tint(n()),'#ff545f')
  }
  Object.assign(n(),{status:'过期',aiReviewState:'UNREVIEWED',aiReviewCount:0,reviewStatus:'NO',humanReviewStale:false})
  assert(skyMatch(n(),'old')&&!skyMatch(n(),'noted'));assert(!pulse(n()));assert.equal(tint(n()),'#aab3c0')
 })
 check('real import edges: empty, singleton, twenty thousand, reversed ids',()=>{
  window.noteRows([])
  for(const size of [0,1,20000]){
   const source={origin:'My Diary',nodes:Array.from({length:size},(_,i)=>({
    id:'entry-'+i,title:'synthetic '+i,kind:'CLAIM',domains:[i%2?'A':'B','cross'],
    status:i%1000===0?'冲突':'正常'
   }))}
   assert(freshFixture(JSON.stringify(source)));switchTo(5)
   const count=Math.ceil(size/1000)
   assert.equal(skyCounts(db.nodes).all,size);assert.equal(skyCounts(db.nodes).conflict,count)
   assert.equal(skyIndex.reduce((acc,g)=>acc+g.nodes.length,0),size)
   skyHome();skyFilter('conflict');const ids=skyRows().map(n=>n.id).sort()
   assert.equal(ids.length,count)
   if(size){skyPick(skyRows()[0].i);const id=focus.id;source.nodes.reverse()
    assert(receiveAtlas(JSON.stringify(source)));assert.equal(focus.id,id)
    assert(window.skyBack());assert.equal(sky.filter,'conflict');assert.deepEqual(skyRows().map(n=>n.id).sort(),ids)}
  }
 })
 assert.equal(outcomes.length,0,outcomes.join(' | '))
}


// Geometry changes only the presentation. Every real relation, primary domain
// and record remains available; scope changes reuse the original positions.
{
 const fixture={origin:'My Diary',nodes:[],edges:[]}
 for(let i=0;i<90;i++){
  fixture.nodes.push({id:'three-'+i,title:'three '+i,kind:'CLAIM',domains:['domain '+(i%3),'cross']})
  if(i%15)fixture.edges.push(['three-'+i,'three-'+(i-i%15),'real edge'])
  if(i&&i%15===0)fixture.edges.push(['three-'+i,'three-'+(i-15),'cross cluster'])
 }
 fixture.nodes.push({id:'three-record',title:'raw fixture',kind:'RECORD',topic:'domain 0'})
 fixture.edges.push(['three-record','three-0','real source'])
 assert(freshFixture(JSON.stringify(fixture)));switchTo(1);draw()
 const geometryKey=()=>all.filter(n=>n.kind!=='RECORD').map(n=>[n.id,n.x,n.y,n.z])
 const coords=geometryKey(),keyed=new Map(coords.map(([id,...xyz])=>[id,xyz]))
 assert.equal(all.length,90);assert.equal(links.length,fixture.edges.length-1)
 assert(coords.every(row=>row.slice(1).every(Number.isFinite)))
 assert(new Set(coords.map(row=>row[3].toFixed(3))).size>40,'layout must occupy actual 3D space')
 assert(all.every(n=>n.second===undefined),'domain membership must not split spheres')
 const dist=(a,b)=>Math.hypot(...keyed.get(a).map((x,i)=>x-keyed.get(b)[i]))
 const actual=fixture.edges.filter(e=>e[0]!=='three-record').reduce((v,[a,b])=>v+dist(a,b),0)/(fixture.edges.length-1)
 const arbitrary=Array.from({length:45},(_,i)=>dist('three-'+i,'three-'+(i+45))).reduce((a,b)=>a+b,0)/45
 assert(actual<arbitrary,'real linked nodes should be closer than unrelated samples')
 switchTo(0);draw();assert.deepEqual(geometryKey(),coords);assert.equal(all.length,91);assert.equal(links.length,fixture.edges.length)
 switchTo(1);draw();assert.deepEqual(geometryKey(),coords)
 yaw=.30;pitch=-.23;k=2.1;panX=.11;panY=-.16;toggleLabels();draw()
 assert.equal(labelHits.length,0);select(0)
 switchTo(5);switchTo(1);draw()
 assert.deepEqual([yaw,pitch,k,panX,panY,labelsShown],[.30,-.23,2.1,.11,-.16,false])
 assert.equal(focus.id,'three-0')
 toggleLabels();draw();assert(labelHits.length>0)
 assert(!labelHits.some((a,i)=>labelHits.slice(i+1).some(b=>Math.abs(a.x-b.x)<a.l+b.l&&Math.abs(a.y-b.y)<15)))
 reset();draw();assert.deepEqual([yaw,pitch,k,panX,panY],[0,0,1,0,0])
 assert(!focus);assert.deepEqual(geometryKey(),coords)
 assert(receiveAtlas(JSON.stringify(fixture)));draw();assert.deepEqual(geometryKey(),coords)
 console.log('PASS topology-driven 3D, single-color nodes, true edges, persistent camera and collision-safe labels')
}
`)

// Boot the real packed script with a single persistent canvas and a synthetic
// WebGL context. A restore replaces GPU resources, not the graph, camera or
// caption layer. Repeated recovery used to register another pair of listeners.
{
 const vm=require('node:vm'),listeners=new Map(),els={}
 const recovery={lost:false,fail:false,builds:0}
 const gradient={addColorStop(){}}
 const drawContext=new Proxy({
  measureText:t=>({width:t.length*8}),
  createRadialGradient:()=>gradient
 },{get:(o,k)=>o[k]||(()=>{})})
 const mockGL=new Proxy({
  NO_ERROR:0,isContextLost:()=>recovery.lost,
  createProgram:()=>({}),createShader:()=>({}),createBuffer:()=>({}),
  getShaderParameter:()=>true,getProgramParameter:()=>true,
  getParameter:()=>[1,256],getAttribLocation:()=>0,getUniformLocation:()=>({}),
  getError:()=>0
 },{get:(o,k)=>k in o?o[k]:(()=>{})})
 const element=()=>({style:{},value:'',getContext:()=>drawContext,
  getBoundingClientRect:()=>({width:390,height:400,left:0,top:0})})
 const gpu=element()
 gpu.getContext=()=>{recovery.builds++;return recovery.fail?null:mockGL}
 gpu.addEventListener=(type,fn)=>{if(!listeners.has(type))listeners.set(type,[]);listeners.get(type).push(fn)}
 const dispatch=type=>{
  let prevented=false
  for(const fn of [...(listeners.get(type)||[])])fn({preventDefault:()=>{prevented=true}})
  return prevented
 }
 const env={assert,console,recovery,dispatch,listenerCount:type=>(listeners.get(type)||[]).length,
  document:{hidden:true,createElement:()=>element(),getElementById:id=>id==='geometry'?gpu:els[id]??=element()},
  devicePixelRatio:2,requestAnimationFrame:()=>1,addEventListener(){},setTimeout:()=>1,clearTimeout(){}}
 env.window=env
 const source=fs.readFileSync('app/src/main/assets/atlas3d.html','utf8').split('<script>')[1].split('</script>')[0]
 vm.runInNewContext(source+`
  const data={origin:'My Diary',nodes:[{id:'center',title:'Selected',kind:'CLAIM',topic:'A'},
   {id:'peer',title:'Related',kind:'CLAIM',topic:'B'},{id:'other',title:'Other',kind:'CLAIM',topic:'A'}],
   edges:[['center','peer','test']]}
  assert(receiveAtlas(JSON.stringify(data)));select(0)
  yaw=.3;pitch=-.2;k=1.3;panX=.02;panY=-.04;draw()
  assert.equal($('render-mode').textContent,'WebGL 3D')
  assert(labelHits.length>0)
  const state=()=>JSON.stringify({camera:[yaw,pitch,k,panX,panY],focus:focus?.id,
   links:links.length,nodes:all.map(n=>[n.id,n.x,n.y,n.z]),labels:labelsShown,
   labelIds:labelHits.map(b=>b.n.id)})
  const initial=state(),increments=[]
  assert.equal(recovery.builds,1)
  for(let i=0;i<5;i++){
   recovery.lost=true;assert(dispatch('webglcontextlost'));draw()
   assert.equal($('render-mode').textContent,'Canvas 3D')
   assert.equal(state(),initial)
   const before=recovery.builds
   recovery.lost=false;dispatch('webglcontextrestored');draw()
   increments.push(recovery.builds-before)
   assert.equal($('render-mode').textContent,'WebGL 3D')
   assert.equal(state(),initial)
  }
  assert.equal(JSON.stringify(increments),'[1,1,1,1,1]','one GPU rebuild per context restore, actual '+increments)
  assert.equal(listenerCount('webglcontextlost'),1);assert.equal(listenerCount('webglcontextrestored'),1)
  const beforeDuplicate=recovery.builds;dispatch('webglcontextrestored');assert.equal(recovery.builds,beforeDuplicate)
  // Failed recreation must remain a usable Canvas graph, then recover on the
  // next genuine event; it must not install more callbacks.
  recovery.lost=true;dispatch('webglcontextlost');recovery.lost=false;recovery.fail=true
  dispatch('webglcontextrestored');draw();assert.equal($('render-mode').textContent,'Canvas 3D');assert.equal(state(),initial)
  recovery.lost=true;dispatch('webglcontextlost');recovery.lost=false;recovery.fail=false
  dispatch('webglcontextrestored');draw();assert.equal($('render-mode').textContent,'WebGL 3D');assert.equal(state(),initial)
  assert.equal(listenerCount('webglcontextrestored'),1)
  console.log('PASS GPU context recovery 5x: one rebuild each, failure fallback, duplicate restore ignored, view and captions preserved')
 `,env)
}
