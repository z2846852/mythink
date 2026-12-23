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
assert(!receiveAtlas('{"nodes":[{}]}'))
`)
