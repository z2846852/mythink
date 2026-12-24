const assert=require('node:assert'),fs=require('fs')
const ctx={setTransform(){},beginPath(){},arc(){},fill(){},stroke(){}},els={}
global.window=global;global.document={getElementById:id=>els[id]??={getContext:()=>ctx,style:{},value:'',getBoundingClientRect:()=>({width:1100,height:600})}}
global.devicePixelRatio=1;global.requestAnimationFrame=()=>1;global.addEventListener=()=>{}
global.location={protocol:'https:',hostname:'localhost'}
const code=fs.readFileSync('app/src/main/assets/atlas3d.html','utf8').split('<script>')[1].split('</script>')[0]
const run=new Function('assert','return (async()=>{'+code+`
assert(!$('modal').hidden)
assert(!original)
session='SYNTHETIC'
global.fetch=async(path,args)=>{
 assert.equal(args.headers['X-Atlas'],session)
 assert.equal(args.cache,'no-store')
 if(path==='/graph')return {ok:true,text:async()=>JSON.stringify({nodes:[{id:'d',title:'Demo',kind:'CLAIM',status:'冲突'}]})}
 throw Error('Unexpected write')
}
await pull()
assert(!window.focusKnowledge('d'))
assert.equal(db.nodes.length,1);select(0);assert(!$('card').innerHTML.includes('noteBody'))
assert.equal(typeof compose,'undefined')
assert(!$('top').innerHTML.includes('写 Raw'))
switchTo(5);skyFilter('conflict');skyPick(0)
assert.equal(focus.id,'d')
assert(!$('card').innerHTML.includes('markReview(')&&!$('card').innerHTML.includes('noteBody'))
assert(!activeConflict({status:'冲突',reviewSource:'human',reviewStatus:'OK',reviewBound:true}))
assert(activeConflict({status:'冲突',reviewSource:'human',reviewStatus:'OK',reviewBound:true,humanReviewStale:true}))
back();switchTo(1)
// A transient refresh failure does not wipe the paired graph or current user view.
setAiFilter('PENDING');focusNode(all[0]);yaw=.4;pitch=.1;k=2
global.fetch=async()=>{throw Error('offline fixture')}
await pull()
assert.equal(session,'SYNTHETIC');assert.equal(db.nodes.length,1)
assert.equal(aiFilter,'PENDING');assert.equal(focus.id,'d');assert.deepEqual([yaw,pitch,k],[.4,.1,2])
assert($('top').innerHTML.includes('刷新失败 · 保留上次图谱'))
global.fetch=async()=>({ok:true,text:async()=>JSON.stringify({nodes:[{id:'d',title:'Demo',kind:'CLAIM',status:'冲突'}]})})
await pull();assert.equal(aiFilter,'PENDING');assert.equal(focus.id,'d');assert(!$('top').innerHTML.includes('刷新失败'))
// Two refreshes of the same pairing: late successes and stale authentication failures must be ignored.
for(const rejected of [false,true]){
 const requests=[];global.fetch=()=>new Promise(resolve=>requests.push(resolve))
 const old=pull(),recent=pull()
 const reply=title=>({ok:true,text:async()=>JSON.stringify({nodes:[{id:'d',title,kind:'CLAIM'}]})})
 requests[1](reply('Latest'));await recent
 requests[0](rejected?{ok:false,status:403,text:async()=>'old'}:reply('Outdated'));await old
 assert.equal(session,'SYNTHETIC');assert.equal(db.nodes[0].title,'Latest')
}
// An explicitly rejected pairing token still locks and releases local view state.
global.fetch=async()=>({ok:false,status:403,text:async()=>'forbidden'})
await pull();assert(!session);assert.equal(db.nodes.length,0)
lockScreen()
assert.equal(db.nodes.length,0)
assert.equal(skyIndex.length,0);assert.equal(skyPoints.length,0);assert.equal($('sky').innerHTML,'')
assert(!session)
console.log('Remote UI PASS')
})()`)
run(assert).catch(e=>{console.error(e);process.exitCode=1})
