const assert=require('node:assert'),fs=require('fs')
const noop=()=>{},ctx=new Proxy({measureText:t=>({width:t.length*12})},{get:(o,k)=>o[k]||noop})
const els={}
global.window=global;global.document={getElementById:id=>els[id]??={getContext:()=>ctx,style:{},focus:noop,value:"",getBoundingClientRect:()=>({width:390,height:400,left:0,top:0})}}
global.devicePixelRatio=2;global.requestAnimationFrame=()=>1;global.addEventListener=noop
eval(fs.readFileSync('app/src/main/assets/atlas3d.html','utf8').split('<script>')[1].split('</script>')[0]+ `
assert(receiveAtlas(JSON.stringify({origin:'本机',nodes:[{id:'a',title:'<img src=x>',topic:'test'}]})))
toggleDemo()
for(let i of [1,0,2,3,4]){
 switchTo(i);draw();console.log($('top').innerHTML.slice(0,55))
 if(i===0){assert.equal(visible.length,20508);onlyBad=true;refresh();draw();assert(visible.every(n=>n.bad))}
 if(i<4){select(0);draw();back();draw()}
}
assert($('tree').innerHTML.includes('个提交'));expanded=true;timeline();review(1)
search();$('q').value='DFX';results();jump(0);draw();assert(focus.title==='DFX');evidence()
toggleDemo();assert(db===original);select(0);draw();assert(!$('card').innerHTML.includes('<img'))
assert(receiveAtlas(JSON.stringify({origin:'My Diary',nodes:[
 {id:'a',kind:'CLAIM',title:'one',reviewRequired:true,status:'冲突',reviewStatus:'OK',sources:[{date:'2025-04-12',quote:'first'},{date:'2025-04-13',quote:'second'}]},
 {id:'b',kind:'RECORD',title:'two',sources:[{date:'2024-02-02'}]}],edges:[['a','b','source']]})))
select(0)
assert(!$('card').innerHTML.includes('markReview('))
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
assert.equal(chronology(db.nodes[0]).length,3)
switchTo(4);assert($('tree').innerHTML.includes('2025-04-12'))
openRecord(1);assert.equal(focus.id,'b')
assert(receiveAtlas(JSON.stringify({origin:'My Diary',nodes:[{id:'c',kind:'CLAIM',title:'ordinary'}]})))
select(0);clickAction('card','确认');assert(location.href.endsWith('decision=OK'))
clickAction('card','过期');assert(location.href.endsWith('decision=NO'))
assert(!receiveAtlas('{"nodes":[{}]}'))
assert(receiveAtlas(JSON.stringify({origin:'My Diary',nodes:[
 {id:'x',title:'Dream',topic:'A',kind:'CLAIM'},
 {id:'y',title:'Garden',topic:'B',kind:'CLAIM'},
 {id:'z',title:'Cloud',topic:'C',kind:'CLAIM'}],edges:[['y','z','link']]})))
for(const view of [0,1,2]){
 switchTo(view);k=.76;yaw=.27;pitch=-.18;draw()
 const coords=()=>visible.map(n=>[n.px,n.py,n.r])
 const before=coords(),labelsBefore=labelHits.map(b=>b.n.title)
 const alpha=[],lines=[]
 ctx.lineTo=(x,y)=>lines.push([x,y])
 ctx.fill=()=>alpha.push(ctx.globalAlpha)
 select(0);draw()
 assert.equal(focus,all[0]);assert.deepEqual(coords(),before)
 assert.equal(lines.length,links.length);assert(alpha.every(v=>v===1))
 assert.deepEqual(labelHits.map(b=>b.n.title),labelsBefore)
 select(1);draw();back();draw();assert.equal(focus,all[0])
 assert.deepEqual(coords(),before)
 select(0);assert(!focus);back()
 assert.deepEqual([mode,k,yaw,pitch],[view,.76,.27,-.18])
}
`)
