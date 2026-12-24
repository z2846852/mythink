const assert=require('node:assert'),fs=require('fs')
const ctx={setTransform(){}},els={}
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
// A transient refresh failure does not wipe the paired graph or current user view.
setAiFilter('PENDING');focusNode(all[0]);yaw=.4;pitch=.1;k=2
global.fetch=async()=>{throw Error('offline fixture')}
await pull()
assert.equal(session,'SYNTHETIC');assert.equal(db.nodes.length,1)
assert.equal(aiFilter,'PENDING');assert.equal(focus.id,'d');assert.deepEqual([yaw,pitch,k],[.4,.1,2])
assert($('top').innerHTML.includes('刷新失败 · 保留上次图谱'))
global.fetch=async()=>({ok:true,text:async()=>JSON.stringify({nodes:[{id:'d',title:'Demo',kind:'CLAIM',status:'冲突'}]})})
await pull();assert.equal(aiFilter,'PENDING');assert.equal(focus.id,'d');assert(!$('top').innerHTML.includes('刷新失败'))
// An explicitly rejected pairing token still locks and releases local view state.
global.fetch=async()=>({ok:false,status:403,text:async()=>'forbidden'})
await pull();assert(!session);assert.equal(db.nodes.length,0)
lockScreen()
assert.equal(db.nodes.length,0)
assert(!session)
console.log('Remote UI PASS')
})()`)
run(assert).catch(e=>{console.error(e);process.exitCode=1})
