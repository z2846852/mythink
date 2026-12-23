package com.z2846852.mysoul

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.view.Window
import android.webkit.*
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executor

/** WebView renders graph data and requests actions; native controls private-repo reads and writes. */
internal class Atlas3D(private val host:Activity,private val worker:Executor,token:String) {
    private val journal=AtlasJournal(host.applicationContext,token)
    private var lan:AtlasLan?=null
    private var starting=false
    private val network=java.util.concurrent.Executors.newSingleThreadExecutor()
    private val syncText=TextView(host)
    private val retry=Button(host)
    private var syncing=false
    private var reviewing=false
    private var again=false
    private var preferCloud=true
    private var displayed:String?=null
    private val dialog=Dialog(host)
    private val web=WebView(host)
    private val status=TextView(host)
    private var generation=0
    private var ready=false
    private var pending:String?=null

    fun close(){lan?.stop();dialog.dismiss()}
    fun show(onClose:()->Unit){
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val col=LinearLayout(host).apply{
            orientation=LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(10,17,29))
        }
        val bar=LinearLayout(host).apply{gravity=android.view.Gravity.CENTER_VERTICAL}
        status.setTextColor(Color.WHITE)
        status.textSize=16f
        status.setPadding(24,0,0,0)
        status.text="3D 知识图谱"
        bar.addView(status,LinearLayout.LayoutParams(0,-2,1f))
        fun button(title:String,tap:()->Unit){
            bar.addView(Button(host).apply{
                text=title
                setTextColor(Color.rgb(104,223,205))
                setBackgroundColor(Color.TRANSPARENT)
                setPadding(14,0,14,0)
                textSize=14f
                minWidth=0
                minimumWidth=0
                setOnClickListener{tap()}
            })
        }
        button("Raw 记录"){inbox()}
        button("共享"){share()}
        button("本机"){load(null)}
        button("私仓"){load(null,true);sync()}
        button("导入"){
            runCatching {
                host.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type="*/*"
                },7314)
            }.onFailure{toast("无法打开文件选择器")}
        }
        button("关闭"){dialog.dismiss()}
        col.addView(HorizontalScrollView(host).apply{addView(bar)})
        val strip=LinearLayout(host).apply{
            gravity=android.view.Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.rgb(18,34,51))
            setPadding(18,0,12,0)
        }
        syncText.textSize=13f
        strip.addView(syncText,LinearLayout.LayoutParams(0,-2,1f))
        fun compact(b:Button,title:String,action:()->Unit){
            b.apply{
                text=title
                textSize=13f
                minWidth=0
                minimumWidth=0
                setPadding(18,0,18,0)
                setTextColor(Color.rgb(113,229,205))
                setBackgroundColor(Color.TRANSPARENT)
                setOnClickListener{action()}
            }
            strip.addView(b)
        }
        compact(retry,"立即同步"){sync()}
        compact(Button(host),"＋ 写 Raw"){input()}
        col.addView(strip)
        col.addView(web,LinearLayout.LayoutParams(-1,0,1f))
        web.setBackgroundColor(Color.rgb(10,17,29))
        web.settings.apply{
            allowFileAccess=false
            allowContentAccess=false
            blockNetworkLoads=true
            javaScriptEnabled=true
        }
        web.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean{
                val uri=request.url
                if(request.isForMainFrame&&request.hasGesture()){
                    if(uri.scheme=="atlas-note"&&uri.host=="node"){
                        val key=uri.getQueryParameter("id").orEmpty()
                        if(key.length in 1..500&&key.none{it.isISOControl()})input(key)
                    }else if(uri.scheme=="atlas-review"&&uri.host=="node"){
                        val key=uri.getQueryParameter("id").orEmpty()
                        val decision=uri.getQueryParameter("decision").orEmpty()
                        if(key.length in 1..500&&key.none{it.isISOControl()}&&decision in setOf("OK","NO"))
                            reviewNode(key,decision)
                    }
                }
                return true
            }
            override fun onPageFinished(view:WebView,url:String){
                ready=true
                flush()
            }
            override fun onRenderProcessGone(view:WebView,detail:RenderProcessGoneDetail):Boolean{
                dialog.dismiss()
                toast("图谱渲染已中断，请重新打开")
                return true
            }
        }
        dialog.setContentView(col)
        dialog.setOnDismissListener{
            generation++
            lan?.stop()
            lan=null
            network.shutdown()
            col.removeView(web)
            web.destroy()
            onClose()
        }
        dialog.show()
        dialog.window?.setLayout(-1,-1)
        val html=host.assets.open("atlas3d.html").bufferedReader().use{it.readText()}
        web.loadDataWithBaseURL("https://atlas.invalid/",html,"text/html","UTF-8",null)
        load(null,true)
        sync()
    }
    private fun toast(message:String)=Toast.makeText(host,message,Toast.LENGTH_LONG).show()
    private fun flush(){
        if(!ready || !dialog.isShowing)return
        val payload=pending?:return
        pending=null
        web.evaluateJavascript("window.receiveAtlas("+JSONObject.quote(payload)+")"){
            if(it=="true" && dialog.isShowing){displayed=payload;refreshNotes()}
            if(it!="true" && dialog.isShowing)toast("数据格式不符，保留原视图。请查看格式说明")
        }
    }
    fun load(uri:Uri?,cloud:Boolean=false){
        preferCloud=cloud
        val id=++generation
        pending=null
        status.text="正在读取…"
        worker.execute{
            val result=runCatching{
                if(uri==null) (if(cloud)journal.cached()?:local() else local()) else {
                    val text=host.contentResolver.openInputStream(uri)!!.bufferedReader().use{reader->
                        val buf=CharArray(8192)
                        val out=StringBuilder()
                        while(true){
                            val count=reader.read(buf)
                            if(count<0)break
                            require(out.length+count<=8000000)
                            out.append(buf,0,count)
                        }
                        out.toString()
                    }
                    JSONObject(text).put("origin","导入").toString()
                }
            }
            host.runOnUiThread{
                if(cloud&&id==generation)result.onSuccess{lan?.graph=it}
                if(id==generation && dialog.isShowing){
                    status.text="3D 知识图谱"
                    result.onSuccess{pending=it;flush()}
                        .onFailure{toast("读取失败，请检查本机资料或 JSON 格式（最多 800 万字符）")}
                }
            }
        }
    }
    private fun local():String{
        val g=LifeKnowledgeLocal.load(host.applicationContext)
        val nodes=JSONArray()
        val edges=JSONArray()
        for(n in g.nodes){
            val refs=JSONArray()
            for(s in n.sources)refs.put(JSONObject().put("label",s.label).put("locator",s.locator)
                .put("quote",s.quote.take(200)).put("date",s.date))
            nodes.put(JSONObject().put("id",n.id).put("title",n.title).put("topic",n.topic)
                .put("kind",n.kind.name).put("summary",n.summary.take(500)).put("sources",refs))
        }
        for(e in g.edges)edges.put(JSONArray().put(e.from).put(e.to).put(e.label))
        return AtlasRaw.merge(JSONObject().put("origin","本机").put("nodes",nodes).put("edges",edges)
            .put("warnings",JSONArray(g.warnings)),journal.read()).toString()
    }
    private fun <T> job(label:String,task:()->T,done:(T)->Unit){
        status.text=label
        worker.execute{
            val result=runCatching(task)
            host.runOnUiThread{
                if(dialog.isShowing&&!host.isDestroyed){
                    status.text="3D 知识图谱"
                    result.onSuccess(done).onFailure{
                        val hint=if(it is IllegalStateException)it.message else null
                        toast(label+"失败 · "+(hint?:"请检查连接、格式和引用，已保存的本机记录保留"))
                    }
                }
            }
        }
    }
    private fun options(title:String,items:List<Pair<String,()->Unit>>){
        android.app.AlertDialog.Builder(host).setTitle(title)
            .setItems(items.map{it.first}.toTypedArray()){_,i->items[i].second()}
            .setNegativeButton("返回",null).show()
    }
    private fun sync(){
        if(!dialog.isShowing||host.isDestroyed)return
        if(syncing){again=true;return}
        syncing=true
        val view=generation
        syncText.text="正在同步…"
        syncText.setTextColor(Color.rgb(134,197,255))
        retry.isEnabled=false
        retry.text="同步中"
        network.execute{
            val before=runCatching{AtlasQueue.pending(journal.read())}.getOrDefault(0)
            host.runOnUiThread{if(dialog.isShowing)syncText.text="正在同步 · 待上传 "+before}
            val push=runCatching{journal.upload(false)}
            val pull=runCatching{journal.download()}
            val rows=runCatching{journal.read()}.getOrNull()
            val count=rows?.let{AtlasQueue.pending(it)}?:0
            val waiting=rows?.objects()?.count{it.optString("_sync")=="sent" && state(it)=="待处理"}?:0
            host.runOnUiThread{
                syncing=false
                if(!dialog.isShowing||host.isDestroyed)return@runOnUiThread
                val error=push.exceptionOrNull()?:pull.exceptionOrNull()
                retry.isEnabled=true
                retry.text=if(error==null)"立即同步" else "重试"
                syncText.setTextColor(if(error==null)Color.rgb(112,231,204) else Color.rgb(255,187,107))
                val reason=when(val msg=error?.message){
                    "HTTP 401","HTTP 403"->"检查 GitHub 权限"
                    "HTTP 409","HTTP 422"->"远端更新，请重试"
                    else->if(error is IllegalStateException)msg?.take(28)?:"失败" else "检查网络或数据"
                }
                syncText.text=when{
                    push.isFailure->"待同步 "+count+" · "+reason
                    pull.isFailure->"Raw 已同步 · 读图失败"
                    count>0->"待同步 "+count
                    else->"已同步 · 待处理 "+waiting
                }
                pull.getOrNull()?.let{cloud->
                    lan?.graph=cloud
                    if(view==generation && preferCloud && displayed!=cloud){
                        generation++
                        pending=cloud
                        status.text="3D 知识图谱"
                        flush()
                    }
                }
                refreshNotes()
                if(again){again=false;sync()}
            }
        }
    }
    private fun state(n:JSONObject):String=when{
        n.optString("_sync")=="pending"->if(syncing)"正在同步" else "待同步"
        !n.has("_sync")->"仅本机"
        n.optString("status")=="feedback"->"产品反馈"
        n.has("result")||n.optString("status")=="processed"->"已处理"
        else->"待处理"
    }
    private fun inbox(){
        job("读取原文",{journal.read().objects()}){list->
            val actions=mutableListOf<Pair<String,()->Unit>>()
            actions.add("＋ 写 Raw" to {input()})
            actions.add((if(syncing)"正在同步…" else "立即同步 My Diary") to {sync()})
            actions.add("查看 My Diary 最新图谱" to {load(null,true);sync()})
            for(b in list.asReversed().sortedBy{if(it.optString("_sync")=="pending")0 else 1}){
                val label=state(b)
                actions.add(("["+label+"]  "+b.getString("raw").take(36)) to {
                    val d=android.app.AlertDialog.Builder(host).setTitle(label+" · "+b.optString("date"))
                        .setMessage(b.getString("raw")+"\n\n"+b.optString("note")).setNegativeButton("关闭",null)
                    if(!b.has("_sync"))d.setPositiveButton("上传"){_,_->
                        job("加入队列",{journal.add(b.getString("raw"))}){sync()}
                    }
                    d.show()
                    Unit
                })
            }
            options("Raw · "+list.size+" 批",actions)
        }
    }
    private var revision=0
    private fun refreshNotes(){
        if(!ready || !dialog.isShowing)return
        val ticket=++revision
        worker.execute{
            val ids=runCatching{
                val result=JSONArray()
                for(b in journal.read().objects()){
                    if(b.has("result") || b.optString("status") in listOf("processed","feedback"))continue
                    val header=b.optString("raw").substringBefore('\n')
                    if(header.startsWith("@atlas:"))result.put(header.removePrefix("@atlas:"))
                }
                result.toString()
            }.getOrNull()
            host.runOnUiThread{
                if(ids!=null && ticket==revision && dialog.isShowing)
                    web.evaluateJavascript("window.noteIds("+ids+")",null)
            }
        }
    }
    private fun input(node:String?=null){
        val prefix=if(node==null)"" else "@atlas:"+node+"\n"
        val field=EditText(host).apply{hint="多段原文可用空行分隔，最多 16000 字符";minLines=5;maxLines=12}
        val d=android.app.AlertDialog.Builder(host).setTitle(if(node==null)"写 Raw · 自动上传至私有 My Diary" else "节点备注 · My Diary\n"+node.take(60)).setView(field)
            .setPositiveButton("保存并同步",null).setNegativeButton("取消",null).show()
        d.getButton(-1).setOnClickListener{
            val raw=field.text.toString().trim()
            if(raw.isEmpty() || raw.length+prefix.length>16000){toast("请输入 1 至 "+(16000-prefix.length)+" 字符");return@setOnClickListener}
            d.getButton(-1).isEnabled=false
            worker.execute{
                val saved=runCatching{journal.add(prefix+raw)}
                host.runOnUiThread{
                    if(d.isShowing){
                        d.getButton(-1).isEnabled=true
                        saved.onSuccess{d.dismiss();refreshNotes();sync()}.onFailure{toast("保存失败，原文仍在输入框中")}
                    }
                }
            }
        }
    }
    private fun reviewNode(nodeId:String,decision:String){
        val payload=displayed?:return
        val graph=runCatching{JSONObject(payload)}.getOrNull()?:return
        if(graph.optString("origin")!="My Diary"){toast("请在 AI 日记的 My Diary 私仓图谱中复核");return}
        val nodes=runCatching{graph.getJSONArray("nodes").objects()}.getOrNull().orEmpty()
        val node=nodes.firstOrNull{it.optString("id")==nodeId}
        if(node==null||node.optString("kind")=="TOPIC"||node.optString("kind")=="RECORD"){
            toast("只能复核知识点");return
        }
        if(reviewing){toast("复核状态正在保存");return}
        reviewing=true
        status.text="正在保存复核状态…"
        network.execute{
            val result=runCatching{journal.markReviewed(nodeId,decision)}
            host.runOnUiThread{
                reviewing=false
                if(!dialog.isShowing||host.isDestroyed)return@runOnUiThread
                status.text="3D 知识图谱"
                result.onSuccess{cloud->
                    lan?.graph=cloud
                    if(preferCloud){
                        generation++
                        pending=cloud
                        flush()
                    }
                    toast(if(decision=="OK")"已确认 OK，状态仅写入 My Diary 私仓"
                        else "已过期 NO，状态仅写入 My Diary 私仓")
                }.onFailure{error->
                    toast("复核未写入；原状态保留。"+(error.message?: "请检查连接").take(70))
                }
            }
        }
    }
    private fun share(){
        val active=lan
        if(active!=null&&active.address.isNotBlank()){
            android.app.AlertDialog.Builder(host).setTitle("家庭共享已开启").setMessage(active.address)
                .setNegativeButton("继续共享",null).setPositiveButton("立即停止"){_,_->active.stop();lan=null}.show()
            return
        }
        if(starting){toast("正在启动共享");return}
        android.app.AlertDialog.Builder(host).setTitle("家庭 Wi-Fi 共享")
            .setMessage("配对后电脑可读取 My Diary 缓存图谱（无缓存时读取本机）、证据及已入图原文。电脑提交的 Raw 将自动上传至私有 My Diary。保持图谱打开，关闭即停。请勿转发配对码。")
            .setNegativeButton("取消",null).setPositiveButton("开启 HTTPS"){_,_->
                if(starting||lan?.address?.isNotBlank()==true)return@setPositiveButton
                starting=true
                status.text="开启共享…"
                worker.execute{
                    val result=runCatching{
                        val html=host.assets.open("atlas3d.html").bufferedReader().use{it.readText()}
                        AtlasLan(host.applicationContext,journal,html){
                            host.runOnUiThread{sync()}
                        }.also{it.graph=journal.cached()?:local();it.start()}
                    }
                    host.runOnUiThread{
                        starting=false
                        if(!dialog.isShowing||host.isDestroyed)result.getOrNull()?.stop()
                        else{
                            status.text="3D 知识图谱"
                            result.onSuccess{lan=it;share()}.onFailure{toast("无法开启共享，请检查家庭 Wi-Fi 与系统证书支持")}
                        }
                    }
                }
            }.show()
    }
}
