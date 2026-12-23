package com.z2846852.mysoul

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.view.Window
import android.webkit.*
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executor

/** WebView receives read-only data. Native controls own imports, sharing and sync. */
internal class Atlas3D(private val host:Activity,private val worker:Executor,token:String) {
    private val journal=AtlasJournal(host.applicationContext,token)
    private var lan:AtlasLan?=null
    private var starting=false
    private var apiKey=""
    private var model="gpt-4.1-mini"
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
        button("Raw"){inbox()}
        button("共享"){share()}
        button("本机"){load(null)}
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
        col.addView(web,LinearLayout.LayoutParams(-1,0,1f))
        web.setBackgroundColor(Color.rgb(10,17,29))
        web.settings.apply{
            allowFileAccess=false
            allowContentAccess=false
            blockNetworkLoads=true
            javaScriptEnabled=true
        }
        web.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest)=true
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
            apiKey=""
            col.removeView(web)
            web.destroy()
            onClose()
        }
        dialog.show()
        dialog.window?.setLayout(-1,-1)
        val html=host.assets.open("atlas3d.html").bufferedReader().use{it.readText()}
        web.loadDataWithBaseURL("https://atlas.invalid/",html,"text/html","UTF-8",null)
        load(null)
    }
    private fun toast(message:String)=Toast.makeText(host,message,Toast.LENGTH_LONG).show()
    private fun flush(){
        if(!ready || !dialog.isShowing)return
        val payload=pending?:return
        pending=null
        web.evaluateJavascript("window.receiveAtlas("+JSONObject.quote(payload)+")"){
            if(it!="true" && dialog.isShowing)toast("数据格式不符，保留原视图。请查看格式说明")
        }
    }
    fun load(uri:Uri?){
        val id=++generation
        pending=null
        status.text="正在读取…"
        worker.execute{
            val result=runCatching{
                if(uri==null) local() else {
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
                if(uri==null)result.onSuccess{lan?.graph=it}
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
    private fun inbox(){
        job("读取原文",{journal.read().objects()}){list->
            val actions=mutableListOf<Pair<String,()->Unit>>()
            actions.add("＋ 输入多段原文" to {input()})
            actions.add("同步 Raw 与图谱到私有 My Diary" to {confirmSync()})
            actions.add("查看私仓图谱快照" to {
                val id=++generation
                job("读取快照",{journal.cloud()}){if(id==generation){pending=it;flush()}}
            })
            for(b in list.asReversed()){
                val state=if(b.has("result"))"已入图" else "待清洗"
                actions.add((state+" · "+b.getString("raw").take(35)) to {process(b)})
            }
            options("Raw · "+list.size+" 批",actions)
        }
    }
    private fun input(){
        val field=EditText(host).apply{hint="多段原文可用空行分隔，最多 16000 字符";minLines=5;maxLines=12}
        val d=android.app.AlertDialog.Builder(host).setTitle("原文先保存在手机").setView(field)
            .setPositiveButton("保存并继续",null).setNegativeButton("取消",null).show()
        d.getButton(-1).setOnClickListener{
            val raw=field.text.toString().trim()
            if(raw.length !in 1..16000){toast("请输入 1 至 16000 字符");return@setOnClickListener}
            d.getButton(-1).isEnabled=false
            worker.execute{
                val saved=runCatching{journal.add(raw)}
                host.runOnUiThread{
                    if(d.isShowing){
                        d.getButton(-1).isEnabled=true
                        saved.onSuccess{d.dismiss();process(it)}.onFailure{toast("保存失败，原文仍在输入框中")}
                    }
                }
            }
        }
    }
    private fun process(b:JSONObject){
        val raw=b.getString("raw")
        val items=mutableListOf<Pair<String,()->Unit>>()
        items.add("查看完整原文" to {android.app.AlertDialog.Builder(host).setMessage(raw).setPositiveButton("返回"){_,_->process(b)}.show()})
        if(b.has("result"))items.add("查看已入图结果" to {preview(b,b.getJSONObject("result"),true)})
        else{
            items.add("AI 清洗 · OpenAI API" to {askAI(b)})
            items.add("复制提示词和原文给其他 AI" to {
                val cb=host.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val clip=android.content.ClipData.newPlainText("Raw",AtlasRaw.instructions+"\n"+JSONObject().put("raw",raw))
                clip.description.extras=android.os.PersistableBundle().apply{putBoolean("android.content.extra.IS_SENSITIVE",true)}
                cb.setPrimaryClip(clip)
                toast("已复制。返回 Raw 选择本批，粘贴 AI 输出")
            })
            items.add("粘贴清洗后的 JSON" to {paste(b)})
        }
        items.add("同步到私有 My Diary" to {confirmSync()})
        options(raw.take(55),items)
    }
    private fun askAI(b:JSONObject){
        val fields=LinearLayout(host).apply{orientation=LinearLayout.VERTICAL}
        val key=EditText(host).apply{
            hint="OpenAI API Key · 仅本次打开期间使用"
            inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            importantForAutofill=android.view.View.IMPORTANT_FOR_AUTOFILL_NO
            setText(apiKey)
        }
        val name=EditText(host).apply{setText(model);hint="模型名称"}
        fields.addView(key);fields.addView(name)
        android.app.AlertDialog.Builder(host).setTitle("AI 清洗")
            .setMessage("仅将本批原文发送至 OpenAI API，可能产生 API 费用。不会发送日记库、图谱或 GitHub 凭据。")
            .setView(fields).setNegativeButton("取消",null).setPositiveButton("发送本批"){_,_->
                apiKey=key.text.toString().trim();model=name.text.toString().trim()
                val k=apiKey;val m=model
                job("AI 清洗",{journal.clean(b.getString("raw"),k,m)}){preview(b,it,false)}
            }.show()
    }
    private fun paste(b:JSONObject){
        val field=EditText(host).apply{minLines=4;maxLines=10;hint="粘贴包含 nodes 和 edges 的 JSON"}
        val d=android.app.AlertDialog.Builder(host).setView(field).setPositiveButton("检查",null).setNegativeButton("取消",null).show()
        d.getButton(-1).setOnClickListener{
            runCatching{AtlasRaw.checked(b.getString("raw"),field.text.toString())}
                .onSuccess{d.dismiss();preview(b,it,false)}
                .onFailure{toast("请检查 JSON、逐字引用、唯一标题及关系两端")}
        }
    }
    private fun preview(b:JSONObject,result:JSONObject,saved:Boolean){
        val text=buildString{
            for(n in result.getJSONArray("nodes").objects()){
                appendLine(n.getString("topic")+" / "+n.getString("title"))
                appendLine(n.getString("summary"))
                appendLine("原文「"+n.getString("quote")+"」\n")
            }
            for(e in result.getJSONArray("edges").objects())appendLine(e.getString("from")+" → "+e.getString("label")+" → "+e.getString("to"))
        }
        val d=android.app.AlertDialog.Builder(host).setTitle(if(saved)"已入图" else "核对知识与证据").setMessage(text)
            .setNegativeButton("返回",null)
        if(!saved)d.setPositiveButton("确认入图"){_,_->
            job("保存",{journal.approve(b.getString("id"),result)}){
                load(null)
                confirmSync()
            }
        }
        d.show()
    }
    private fun confirmSync(){
        android.app.AlertDialog.Builder(host).setTitle("同步到私有 My Diary")
            .setMessage("合并本机和私仓所有 Raw（含待清洗原文），将本机完整生活图谱与证据写入 data/knowledge/atlas/graph.json。覆盖上次快照，Git 保留历史。导入和演示数据不会上传。")
            .setNegativeButton("仅留本机",null).setPositiveButton("同步"){_,_->
                job("私仓同步",{
                    journal.sync()
                    runCatching{
                        val data=local()
                        check(JSONObject(data).getJSONArray("warnings").length()==0)
                        journal.snapshot(data)
                    }.isSuccess
                }){complete->
                    toast(if(complete)"Raw 和本机图谱已同步至私有 My Diary" else "Raw 已同步，图谱快照未更新，请检查本机数据或网络")
                    load(null)
                }
            }.show()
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
            .setMessage("配对后电脑可以读取本机完整生活图谱、证据、已入图原文，并向手机提交 Raw。保持图谱打开，关闭即停。请勿转发配对码。")
            .setNegativeButton("取消",null).setPositiveButton("开启 HTTPS"){_,_->
                if(starting||lan?.address?.isNotBlank()==true)return@setPositiveButton
                starting=true
                status.text="开启共享…"
                worker.execute{
                    val result=runCatching{
                        val html=host.assets.open("atlas3d.html").bufferedReader().use{it.readText()}
                        AtlasLan(host.applicationContext,journal,html).also{it.graph=local();it.start()}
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
