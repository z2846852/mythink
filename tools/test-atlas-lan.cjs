const assert=require('node:assert'),fs=require('fs')
const ctx={setTransform(){},beginPath(){},arc(){},fill(){},stroke(){}},els={}
global.window=global;global.document={getElementById:id=>els[id]??={getContext:()=>ctx,style:{},value:'',getBoundingClientRect:()=>({width:1100,height:600})}}
global.devicePixelRatio=1;global.requestAnimationFrame=()=>1;global.addEventListener=()=>{}
global.location={protocol:'https:',hostname:'localhost'}
const code=fs.readFileSync('app/src/main/assets/atlas3d.html','utf8').split('<script>')[1].split('</script>')[0]
const run=new Function('assert','return (async()=>{'+code+`
assert(!$('modal').hidden)
assert(!original)
const phoneOnly=parse({nodes:[{id:'ledger:fixture',title:'旧标题',kind:'RECORD',sources:[{quote:'OLD_SNAPSHOT'}],
 lifeFacet:'财务',lifeLedger:{title:'private title',sources:[{quote:'PRIVATE_CHANGED_AMOUNT'}]}}]}).nodes[0]
assert.equal(phoneOnly.title,'旧标题');assert.equal(phoneOnly.refs.length,1);assert.equal(phoneOnly.refs[0].quote,'OLD_SNAPSHOT')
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
 requests[1](reply('LAN_CANARY_0826'));await recent
 requests[0](rejected?{ok:false,status:403,text:async()=>'old'}:reply('Outdated'));await old
 assert.equal(session,'SYNTHETIC');assert.equal(db.nodes[0].title,'LAN_CANARY_0826')
}
clearFilters();select(0); assert($('card').innerHTML.includes('LAN_CANARY_0826'))
// An explicitly rejected pairing token still locks and releases local view state.
global.fetch=async()=>({ok:false,status:403,text:async()=>'forbidden'})
await pull();assert(!session);assert.equal(db.nodes.length,0)
lockScreen()
assert.equal(db.nodes.length,0)
assert.equal(skyIndex.length,0);assert.equal(skyPoints.length,0);assert.equal($('sky').innerHTML,'')
assert(!session)

// Private display state must not outlive the LAN pairing, including cached search and detail panels.
for(const id of ['card','modal','top','filters','sky','tree']){
 const html=$(id).innerHTML||''
 assert(!html.includes('LAN_CANARY_0826'),'locked LAN still renders prior field: '+id)
}
assert.equal(focus,null);assert.equal(historyStack.length,0)
assert.equal(matches.length,0);assert.equal(candidates.length,0);assert.equal(drafts.size,0)
assert.equal(myNotes.length,0);assert.equal(saving.size,0)

console.log('Remote UI PASS')
})()`)
run(assert).catch(e=>{console.error(e);process.exitCode=1})

// Native boundary that the browser cannot observe: a configured token is not consent
// to export old notes. Keep all automatic entry points read-only. This call-site
// guard complements the executed Kotlin receiveSources fixture (off-line, no writes).
{
 const android='app/src/main/java/com/z2846852/mysoul/'
 const kt=name=>fs.readFileSync(android+name+'.kt','utf8')
 const readFn=(text,name)=>{
  const begin=new RegExp('\\bfun\\s+'+name+'\\(').exec(text)
  assert(begin,'missing function: '+name)
  const start=text.indexOf('{',begin.index);let depth=0
  for(let i=start;i<text.length;i++){if(text[i]==='{')depth++;else if(text[i]==='}'&&--depth===0)return text.slice(start,i+1)}
  assert.fail('unclosed '+name)
 }
 const host=kt('Atlas3D'),intake=kt('CocoonGraphIntake'),wire=kt('CocoonIntake')
 const load=readFn(host,'loadCache'),pull=readFn(intake,'pull')
 const automatic=[...load.matchAll(/\bsync\(([^)]*)\)/g)].map(x=>x[1].replace(/\s+/g,''))
 assert(automatic.length>0&&automatic.every(x=>x==='allowUpload=false'),'open with or without cache must be read-only')
 assert(!/\b(upload|backupLocalOnce)\s*\(/.test(pull),'migration refresh must not publish local snapshots')
 const allPrivateUploads=(intake.match(/\bcloud\.upload\s*\(/g)||[]).length
 assert.equal(allPrivateUploads,1,'there must be exactly one authorized publishing path')
 assert(/\bcloud\.upload\s*\(/.test(readFn(intake,'backupLocalOnce')))
 assert(!host.includes('CocoonGraphIntake.backupLocalOnce('),'the Think UI no longer offers a backup path')
 assert(host.includes('PersonalLifeFacets.stripFromShared(graph)'))
 assert(host.includes('lan?.graph=shareableGraph(cloud)'),'only approved cloud snapshots reach live sharing')
 assert(!readFn(host,'share').includes('privateScreen('),'family sharing must not read the phone-only life view')
 for(const fetchName of ['download','oldSources']){
  const code=readFn(wire,fetchName)
  assert(!/\b(upload|backupLocalOnce)\s*\(|"PUT"|\bbody\s*=/.test(code),'private '+fetchName+' must only read source files')
 }
 console.log('PASS native atlas: cached and cold opens read only; no Think backup entry; local life stays outside shared snapshots.')
}
