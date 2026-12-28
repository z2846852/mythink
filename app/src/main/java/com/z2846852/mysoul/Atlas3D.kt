package com.z2846852.mysoul

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.view.Window
import android.webkit.*
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executor

/** WebView renders graph data and requests actions; native controls private-repo reads and writes. */
internal class Atlas3D(private val host:Activity,private val worker:Executor,private val token:String,private var initialPlace:String?=null,private val onOpenLedger:((String?)->Unit)?=null,private val moreHistory:(()->Unit)?=null,private var initialNode:String?=null,private val archive:()->Unit) {
    private val journal=AtlasJournal(host.applicationContext,token)
    private val personal by lazy { PersonalLifeFacets.read(host.applicationContext) }
    private fun privateScreen(base:String?):String=PersonalLifeFacets.overlay(base,personal)
    private val actions=ThinkActionPanel(host,worker,journal)
    private var lan:AtlasLan?=null
    private var starting=false
    private val network=java.util.concurrent.Executors.newSingleThreadExecutor()
    private val syncText=TextView(host)
    private val retry=Button(host)
    private var syncing=false
    private var reviewing=false
    private var again=false
    private val preferCloud=true
    private var displayed:String?=null
    private val dialog=object:Dialog(host){
        @Deprecated("兼容系统返回键")
        override fun onBackPressed(){
            if(!ready){cancel();return}
            web.evaluateJavascript("window.skyBack?.()"){handled->
                if(handled!="true"&&isShowing)cancel()
            }
        }
    }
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
        button("纠偏"){
            AtlasCorrectionDialog(host,worker,journal){id,onSuccess->
                web.evaluateJavascript("window.focusKnowledge("+JSONObject.quote(id)+")"){
                    if(it=="true")onSuccess() else toast("当前图谱没有此知识点，请先同步图谱")
                }
            }.show()
        }
        button("更多"){
            val anchor=bar.getChildAt(bar.childCount-2)?:bar
            PopupMenu(host,anchor).apply{
                menu.add("月度复盘与旧记录").setOnMenuItemClickListener{moreHistory?.invoke();true}
                menu.add("旧认知模型").setOnMenuItemClickListener{archive();true}
                menu.add("导入旧资料").setOnMenuItemClickListener{
                    @Suppress("DEPRECATION")
                    host.startActivityForResult(android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("application/json"),7103)
                    true
                }
                menu.add("家庭只读共享").setOnMenuItemClickListener{share();true}
            }.show()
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
                    if(uri.scheme=="atlas-life" && uri.host=="ledger" && onOpenLedger!=null){
                        web.evaluateJavascript("window.lifePlace()"){ place->
                            if(dialog.isShowing && !host.isDestroyed){dialog.dismiss();onOpenLedger.invoke(place)}
                        }
                    }else if(uri.scheme=="atlas-note"&&uri.host=="node"){
                        val key=uri.getQueryParameter("id").orEmpty()
                        if(key.length in 1..500&&key.none{it.isISOControl()}){
                            if(uri.getQueryParameter("inline")=="1")saveInline(key) else input(key)
                        }
                    }else if(uri.scheme=="atlas-action"&&uri.host=="node"){
                        val key=uri.getQueryParameter("id").orEmpty()
                        val target=runCatching{JSONObject(displayed?:return true).getJSONArray("nodes").objects().firstOrNull{it.optString("id")==key}}.getOrNull()
                        if(ActionBridge.valid(key)&&target!=null&&target.optString("kind") !in setOf("TOPIC","RECORD")){
                            when(uri.getQueryParameter("do")){
                                "draft"->actions.handoff(key,"node")
                                "result"->actions.openResults(key,"node")
                            }
                        }
                    }else if(uri.scheme=="atlas-review"&&uri.host=="node"){
                        val key=uri.getQueryParameter("id").orEmpty()
                        val decision=uri.getQueryParameter("decision").orEmpty()
                        if(key.length in 1..500&&key.none{it.isISOControl()}&&decision in AtlasReviewEvents.decisions)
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
        syncText.text="正在读取缓存…"
        loadCache()
    }
    fun importRetained(uri:android.net.Uri){
        if(uri.scheme!="content")return
        worker.execute{
            val imported=runCatching{
                val raw=requireNotNull(host.contentResolver.openInputStream(uri)).use(CocoonGraphIntake::readBounded)
                CocoonIntake.retain(host.applicationContext,raw)
                privateScreen(journal.cached())
            }
            host.runOnUiThread{
                if(dialog.isShowing)imported.fold({ pending=it;flush();toast("旧资料已入本机图谱，原文件保留") },
                    {toast("旧资料未导入，请检查文件；原记录不变")})
            }
        }
    }
    private fun toast(message:String)=Toast.makeText(host,message,Toast.LENGTH_LONG).show()
    private fun flush(){
        if(!ready || !dialog.isShowing)return
        val payload=pending?:return
        pending=null
        web.evaluateJavascript("window.receiveAtlas("+JSONObject.quote(payload)+")"){
            if(it=="true" && dialog.isShowing){
                displayed=payload;refreshNotes()
                initialNode?.let{id->
                    web.evaluateJavascript("window.focusKnowledge("+JSONObject.quote(id)+")"){ok->if(ok=="true")initialNode=null}
                }
                initialPlace?.let{place->
                    initialPlace=null
                    if(place.length in 2..12000)web.evaluateJavascript("window.restoreLifePlace("+JSONObject.quote(place)+")",null)
                }
                val old=runCatching{JSONObject(payload).getJSONArray("nodes").objects().count{n->n.optString("id").startsWith("horizon:")}}.getOrDefault(0)
                if(old>0)syncText.text=syncText.text.toString().substringBefore(" · 已载入旧线索")+" · 已载入旧线索 "+old+" 条"
            }
            if(it!="true" && dialog.isShowing)toast("数据格式不符，保留原视图。请查看格式说明")
        }
    }
    private fun loadCache(){
        val id=++generation
        worker.execute{
            val cached=runCatching{journal.cached()}.getOrNull()
            val local=runCatching{privateScreen(cached)}
            host.runOnUiThread{
                if(id==generation && dialog.isShowing && !syncing){
                    syncText.text=if(cached!=null)"本地图谱缓存" else "本机生活记录"
                    local.onSuccess{pending=it;flush()}.onFailure{
                        syncText.text="部分本机来源暂不可读，原记录保留"
                        cached?.let{pending=it;flush()}
                    }
                    if(token.isNotBlank())sync(allowUpload=false)
                }
            }
        }
    }
    private fun sync(allowUpload:Boolean=true){
        if(!dialog.isShowing||host.isDestroyed)return
        if(syncing){if(allowUpload)again=true;return}
        syncing=true
        val view=generation
        syncText.text="正在同步…"
        syncText.setTextColor(Color.rgb(134,197,255))
        retry.isEnabled=false
        retry.text="同步中"
        network.execute{
            val before=runCatching{journal.pendingSyncCount()}.getOrNull()
            host.runOnUiThread{if(dialog.isShowing)syncText.text=before?.let{"正在同步 · 待上传 "+it}?:"正在核对本机记录…"}
            val pushReview=runCatching{if(allowUpload)journal.uploadReviews()}
            val push=runCatching{if(allowUpload)journal.uploadNotes()}
            val corrections=runCatching{journal.syncDecisions(allowUpload)}
            val pull=runCatching{journal.download()}
            val screen=pull.mapCatching{cloud->cloud?.let(::privateScreen)}
            val rows=runCatching{journal.read()}.getOrNull()
            val pendingCount=runCatching{journal.pendingSyncCount()}
            val count=pendingCount.getOrNull()
            val waiting=rows?.objects()?.count{AtlasQueue.isNote(it) && it.optString("_sync")=="sent" && state(it)=="待处理"}?:0
            host.runOnUiThread{
                syncing=false
                if(!dialog.isShowing||host.isDestroyed)return@runOnUiThread
                val error=pushReview.exceptionOrNull()?:push.exceptionOrNull()?:corrections.exceptionOrNull()?:pull.exceptionOrNull()?:pendingCount.exceptionOrNull()
                retry.isEnabled=true
                retry.text=if(error==null)"立即同步" else "重试"
                syncText.setTextColor(if(error==null)Color.rgb(112,231,204) else Color.rgb(255,187,107))
                val reason=when(val msg=error?.message){
                    "HTTP 401","HTTP 403"->"检查 GitHub 权限"
                    "HTTP 409","HTTP 422"->"远端更新，请重试"
                    else->if(error is IllegalStateException)msg?.take(28)?:"失败" else "检查网络或数据"
                }
                syncText.text=when{
                    pendingCount.isFailure->"本机待同步数无法核对 · "+reason
                    corrections.isFailure->"纠偏同步失败 · 待同步 "+count+" · "+reason
                    (pushReview.isFailure||push.isFailure)->"待同步 "+count+" · "+reason
                    pull.isFailure->"读取失败 · "+(if(displayed==null)"无可用图谱" else "保留缓存")
                    pull.getOrNull()==null->"私仓暂无图谱"
                    count!=null && count>0->"待同步 "+count
                    waiting>0->"已同步 · 备注待处理 "+waiting
                    journal.cocoonTransferWarning->"图谱已更新 · 旧线索同步待重试"
                    else->"私仓已同步"
                }
                pull.getOrNull()?.let{cloud->
                    lan?.graph=shareableGraph(cloud)
                    val local=screen.getOrNull()
                    if(screen.isFailure)syncText.text="本机生活资料暂不可读，保留上个视图"
                    if(local!=null && view==generation && preferCloud && displayed!=local){
                        generation++
                        pending=local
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
    private var revision=0
    private fun refreshNotes(){
        if(!ready || !dialog.isShowing)return
        val ticket=++revision
        worker.execute{
            val ids=runCatching{
                val result=JSONArray()
                for(b in journal.read().objects()){
                    if(!AtlasQueue.isNote(b))continue
                    val raw=b.getString("raw")
                    val done=b.has("result")||b.optString("status") in listOf("processed","feedback")
                    result.put(JSONObject().put("id",raw.substringBefore('\n').removePrefix("@atlas:"))
                        .put("date",b.optString("date")).put("text",raw.substringAfter('\n')).put("state",state(b)).put("pending",!done))
                }
                result.toString()
            }.getOrNull()
            host.runOnUiThread{
                if(ids!=null && ticket==revision && dialog.isShowing)
                    web.evaluateJavascript("window.noteRows(JSON.parse("+JSONObject.quote(ids)+"))",null)
            }
        }
    }
    private fun saveInline(node:String){
        val key=JSONObject.quote(node)
        fun finish(ok:Boolean){
            if(!dialog.isShowing)return
            web.evaluateJavascript("window.finishNote("+key+","+ok+")",null)
            if(!ok)toast("备注未保存，已保留输入，请重试")
            else{toast("已保存备注，原记录保留");refreshNotes();sync()}
        }
        val payload=displayed
        if(payload==null){finish(false);return}
        web.evaluateJavascript("window.getNote("+key+")"){encoded->
            val body=runCatching{JSONArray("["+encoded+"]").getString(0).trim()}.getOrNull()
            if(body.isNullOrBlank()||encoded=="null"){finish(false);return@evaluateJavascript}
            worker.execute{
                val saved=runCatching{
                    val target=JSONObject(payload).getJSONArray("nodes").objects().first{it.getString("id")==node}
                    require(target.optString("kind") !in setOf("TOPIC","RECORD"))
                    journal.add("@atlas:"+node+"\n"+body)
                }
                host.runOnUiThread{finish(saved.isSuccess)}
            }
        }
    }
    private fun input(node:String){
        val valid=runCatching{JSONObject(displayed?:return).let{graph->
            graph.optString("origin")=="My Diary" && graph.getJSONArray("nodes").objects().any{
                it.optString("id")==node && it.optString("kind") !in setOf("TOPIC","RECORD")
            }
        }}.getOrDefault(false)
        if(!valid){toast("请先同步并选择节点");return}
        val prefix="@atlas:"+node+"\n"
        val field=EditText(host).apply{hint="多段原文可用空行分隔，最多 16000 字符";minLines=5;maxLines=12}
        val d=android.app.AlertDialog.Builder(host).setTitle("节点备注 · My Diary\n"+node.take(60)).setView(field)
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
        if(graph.optString("origin")!="My Diary"){toast("请在 My Diary 私仓图谱中复核");return}
        val node=runCatching{graph.getJSONArray("nodes").objects().firstOrNull{it.optString("id")==nodeId}}.getOrNull()
        if(node==null||node.optString("kind") in setOf("TOPIC","RECORD")||decision !in AtlasReviewEvents.decisions){
            toast("只能复核知识点");return
        }
        val key=JSONObject.quote(nodeId)
        if(reviewing){
            web.evaluateJavascript("window.finishNote("+key+",false)",null)
            toast("复核状态正在保存");return
        }
        reviewing=true
        status.text="正在本机保存复核…"
        web.evaluateJavascript("window.getNote("+key+")"){encoded->
            val note=runCatching{JSONArray("["+encoded+"]").getString(0)}.getOrDefault("")
            worker.execute{
                val result=runCatching{journal.markReviewed(nodeId,decision,note,AtlasAIReview.fingerprint(node))}.mapCatching(::privateScreen)
                host.runOnUiThread{
                    reviewing=false
                    if(!dialog.isShowing||host.isDestroyed)return@runOnUiThread
                    status.text="3D 知识图谱"
                    web.evaluateJavascript("window.finishNote("+key+","+result.isSuccess+")",null)
                    result.onSuccess{local->
                        generation++
                        pending=local
                        flush()
                        toast("已保存在本机，待同步；旧判断和原证据保留")
                        sync()
                    }.onFailure{toast("复核未保存，已保留输入，请重试")}
                }
            }
        }
    }
    private fun shareableGraph(raw:String):String {
        val graph=JSONObject(raw)
        PersonalLifeFacets.stripFromShared(graph)
        // Local intake contains personal unsynced records; home share remains the original cloud cache scope.
        val nodes=graph.getJSONArray("nodes")
        val hidden=nodes.objects().filter{it.optString("id").startsWith("horizon:")}.mapTo(hashSetOf()){it.getString("id")}
        graph.put("nodes",JSONArray(nodes.objects().filterNot{it.getString("id") in hidden}))
        val links=graph.getJSONArray("edges");val safe=JSONArray()
        for(i in 0 until links.length()){
            val pair=links.optJSONArray(i)
            val a=pair?.getString(0)?:links.getJSONObject(i).getString("from")
            val b=pair?.getString(1)?:links.getJSONObject(i).getString("to")
            if(a !in hidden && b !in hidden)safe.put(links.get(i))
        }
        graph.put("edges",safe)
        graph.remove("aiReviewOrphanHistory")
        for(node in graph.getJSONArray("nodes").objects()){
            // 共享端只需要知道本次判断是否绑定证据，不发送历史和备注。
            val latest=node.optJSONArray("reviewHistory")?.optJSONObject(0)
            node.put("reviewBound",!latest?.optString("evidence_fingerprint").isNullOrEmpty())
            node.remove("reviewHistory");node.remove("legacyChangedFor")
            node.remove("aiReviewHistory")
            node.remove("reviewPending")
        }
        return graph.toString()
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
            .setMessage("配对后电脑只读 My Diary 缓存图谱和证据。保持图谱打开，关闭即停。请勿转发配对码。")
            .setNegativeButton("取消",null).setPositiveButton("开启 HTTPS"){_,_->
                if(starting||lan?.address?.isNotBlank()==true)return@setPositiveButton
                starting=true
                status.text="开启共享…"
                worker.execute{
                    val result=runCatching{
                        val html=host.assets.open("atlas3d.html").bufferedReader().use{it.readText()}
                        AtlasLan(host.applicationContext,html).also{it.graph=shareableGraph(journal.cached()?:error("请先同步私仓图谱"));it.start()}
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
