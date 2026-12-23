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
 if(path==='/graph')return {ok:true,text:async()=>JSON.stringify({nodes:[{id:'d',title:'Demo'}]})}
 assert.equal(path,'/raw')
 assert.equal(args.body,'synthetic')
 return {ok:true,text:async()=>'received'}
}
await pull()
assert.equal(db.nodes.length,1)
compose()
$('rawText').value='synthetic'
await $('submitRaw').onclick()
assert.equal($('feedback').textContent,'received')
lockScreen()
assert.equal(db.nodes.length,0)
assert(!session)
console.log('Remote UI PASS')
})()`)
run(assert).catch(e=>{console.error(e);process.exitCode=1})
