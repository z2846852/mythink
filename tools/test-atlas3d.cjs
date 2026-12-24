const assert=require('node:assert'),fs=require('fs')
const noop=()=>{},ctx=new Proxy({measureText:t=>({width:t.length*12})},{get:(o,k)=>o[k]||noop})
const els={}
global.window=global;global.document={getElementById:id=>els[id]??={getContext:()=>ctx,style:{},focus:noop,value:"",getBoundingClientRect:()=>({width:390,height:400,left:0,top:0})}}
global.devicePixelRatio=2;global.requestAnimationFrame=()=>1;global.addEventListener=noop
eval(fs.readFileSync('app/src/main/assets/atlas3d.html','utf8').split('<script>')[1].split('</script>')[0]+ `
const freshFixture=raw=>{original=null;db=null;return receiveAtlas(raw)}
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
assert.equal(aiState(all[0]),'STALE');assert.equal(tint(all[0]),'#aab3c0')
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
`)
