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

/** Local, read-only viewer. No JS bridge, remote dependencies or persistent imports. */
internal class Atlas3D(private val host:Activity,private val worker:Executor) {
    private val dialog=Dialog(host)
    private val web=WebView(host)
    private val status=TextView(host)
    private var generation=0
    private var ready=false
    private var pending:String?=null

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
                minWidth=0
                minimumWidth=0
                setOnClickListener{tap()}
            })
        }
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
        col.addView(bar)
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
        return JSONObject().put("origin","本机").put("nodes",nodes).put("edges",edges)
            .put("warnings",JSONArray(g.warnings)).toString()
    }
}
