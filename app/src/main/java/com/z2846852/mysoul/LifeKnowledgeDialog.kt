package com.z2846852.mysoul

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Editable
import android.text.TextWatcher
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.content.Context
import android.widget.*
import java.util.concurrent.Executor

/** One local, read-only atlas. Graph, topic list, search and evidence share one snapshot. */
internal class LifeKnowledgeDialog private constructor(private val host:MainActivity,private val worker:Executor){
    companion object {
        fun open(activity:MainActivity, executor:Executor)=LifeKnowledgeDialog(activity,executor).show()
    }
    private val bg=Color.rgb(11,19,33);private val surface=Color.rgb(19,33,52)
    private val ink=Color.rgb(234,242,250);private val muted=Color.rgb(167,185,203)
    private val mint=Color.rgb(108,231,207);private val red=Color.rgb(255,122,126)
    private val line=Color.rgb(44,63,83)
    private val dialog=Dialog(host)
    private val box=LinearLayout(host).also{it.orientation=LinearLayout.VERTICAL;it.setBackgroundColor(bg)}
    private val atlas=FrameLayout(host)
    private val caption=TextView(host);private val state=TextView(host)
    private val search=EditText(host)
    private val results=ListView(host)
    private val chips=LinearLayout(host)
    private val note=TextView(host)
    private var data:LifeKnowledgeGraph?=null
    private var kind:LifeKnowledgeKind?=null
    private var topic:String?=null
    private var dated=false
    private var anchor:String?=null
    private var rows=listOf<LifeKnowledgeNode>()
    private var loading=false
    private var selectedDetail:android.app.AlertDialog?=null
    private fun dp(n:Int)=(n*host.resources.displayMetrics.density+.5f).toInt()
    private fun rounded(color:Int,r:Int=14,stroke:Int=line)=GradientDrawable().apply{
        setColor(color);cornerRadius=dp(r).toFloat();setStroke(dp(1),stroke)
    }
    private fun clickBG(color:Int=surface,stroke:Int=line)=RippleDrawable(ColorStateList.valueOf(0x28ffffff),rounded(color,12,stroke),null)
    private fun label(s:String,size:Int,color:Int=ink,bold:Boolean=false)=TextView(host).apply{
        text=s;textSize=size.toFloat();setTextColor(color);if(bold)setTypeface(typeface,Typeface.BOLD)
    }
    private fun action(s:String,color:Int=mint,onTap:()->Unit)=label(s,14,color,true).apply{
        gravity=Gravity.CENTER;setPadding(dp(12),0,dp(12),0);minHeight=dp(44);isFocusable=true
        background=clickBG();setOnClickListener{onTap()}
    }
    private fun params(w:Int=-1,h:Int=-2)=LinearLayout.LayoutParams(w,h)
    private fun add(v:View,top:Int=0){box.addView(v,params().apply{setMargins(dp(16),dp(top),dp(16),0)})}
    private fun header(){
        val row=LinearLayout(host).apply{gravity=Gravity.CENTER_VERTICAL}
        val title=LinearLayout(host).apply{orientation=LinearLayout.VERTICAL}
        title.addView(label("MY THINK    /    生活档案",11,mint,true))
        title.addView(label("生活知识库",26,ink,true))
        row.addView(title,LinearLayout.LayoutParams(0,-2,1f))
        row.addView(action("刷新"){load()}.apply{contentDescription="重新盘点本机已存资料"})
        row.addView(action("关闭",muted){dialog.dismiss()}.apply{contentDescription="关闭并返回认知"})
        add(row,8)
        search.apply{
            hint="搜索专题、结论或出处";contentDescription="搜索生活知识库";setSingleLine()
            imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setTextColor(ink);setHintTextColor(muted);textSize=16f;setPadding(dp(14),0,dp(14),0)
            background=rounded(surface)
            setOnEditorActionListener{_,_,_->hideKeyboard();true}
            addTextChangedListener(object:TextWatcher{
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){anchor=null;render()}
                override fun afterTextChanged(s:Editable?){}
            })
        }
        box.addView(search,params(-1,dp(44)).apply{setMargins(dp(16),dp(10),dp(16),0)})
        val strip=HorizontalScrollView(host).apply{isHorizontalScrollBarEnabled=false;addView(chips)}
        add(strip,6)
        caption.apply{setTextColor(muted);textSize=12f;setPadding(0,dp(4),0,dp(4))}
        add(caption)
        box.addView(atlas,params(-1,dp(206)).apply{setMargins(dp(12),0,dp(12),0)})
        state.apply{setTextColor(ink);textSize=15f;setTypeface(typeface,Typeface.BOLD);setPadding(0,dp(7),0,dp(4))}
        add(state)
        results.apply{divider=null;cacheColorHint=Color.TRANSPARENT;setPadding(dp(12),0,dp(12),dp(12));clipToPadding=false
            setOnItemClickListener{_,_,i,_->rows.getOrNull(i)?.let(::detail)}
        }
        box.addView(results,LinearLayout.LayoutParams(-1,0,1f))
        note.apply{setTextColor(muted);textSize=12f;setPadding(dp(16),dp(6),dp(16),dp(8))}
        box.addView(note)
    }
    private fun hideKeyboard(){(host.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(search.windowToken,0);search.clearFocus()}
    private fun show(){
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);box.isFocusableInTouchMode=true
        header();dialog.setContentView(box);dialog.setOnDismissListener{selectedDetail?.dismiss()}
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        dialog.show();dialog.window?.setLayout(-1,-1);load()
    }
    private fun load(){
        if(loading)return
        loading=true;note.text="正在读取本机资料…"
        worker.execute{
            val loaded=runCatching{LifeKnowledgeLocal.load(host.applicationContext)}
            host.runOnUiThread{
                if(!dialog.isShowing||host.isFinishing||host.isDestroyed)return@runOnUiThread
                loading=false
                loaded.onSuccess{g->
                    data=g
                    if(g.nodes.none{it.topic==topic})topic=null
                    if(g.nodes.none{it.id==anchor})anchor=null
                    render()
                }.onFailure{note.text=if(data==null)"本机资料暂时无法读取。点刷新重试；原记录未改动。" else "读取失败，仍显示上次结果。"}
            }
        }
    }
    private fun filters(){
        chips.removeAllViews()
        fun chip(s:String,active:Boolean,c:Int,run:()->Unit){
            val v=action(s,if(active)c else muted,run)
            v.isSelected=active;v.background=clickBG(if(active)Color.rgb(39,48,62) else surface,if(active)c else line)
            chips.addView(v,params(-2,dp(40)).apply{marginEnd=dp(5)})
        }
        fun set(k:LifeKnowledgeKind?){kind=k;dated=false;anchor=null;hideKeyboard();render()}
        chip("全部",kind==null&&!dated,mint){set(null)}
        chip("! 知识盲区",kind==LifeKnowledgeKind.BLIND_SPOT,red){set(LifeKnowledgeKind.BLIND_SPOT)}
        chip("! 信息茧房",kind==LifeKnowledgeKind.COCOON,red){set(LifeKnowledgeKind.COCOON)}
        chip("时间线",dated,mint){dated=!dated;kind=null;anchor=null;hideKeyboard();render()}
        chip(topic?:"按专题 ▾",topic!=null,mint){chooseTopic()}
    }
    private fun chooseTopic(){
        val names=data?.nodes.orEmpty().map{it.topic}.distinct().filter{it.isNotBlank()}.sorted()
        val labels=listOf("全部专题")+names
        android.app.AlertDialog.Builder(host).setTitle("按生活专题查看")
            .setItems(labels.toTypedArray()){_,i->topic=names.getOrNull(i-1);anchor=null;hideKeyboard();render()}.show()
    }
    private fun render(){
        val g=data?:return
        filters()
        val query=search.text.toString().trim()
        val allowed=LifeAtlasProjection.topicRows(g,topic)
        rows=g.search(query,kind).filter{allowed==null||it.id in allowed}
        // Default to topics, then reviewable signals, then records. Searching preserves relevance.
        if(query.isBlank()&&kind==null)rows=rows.sortedBy{when{
            it.kind==LifeKnowledgeKind.TOPIC->0;it.kind.isRed->1;else->2}}
        if(dated)rows=rows.mapNotNull{n->LifeAtlasProjection.date(n)?.let{it to n}}
            .sortedByDescending{it.first}.map{it.second}
        val core=anchor?.let{id->g.nodes.firstOrNull{it.id==id}}
        val showMap=!dated && query.isBlank() && rows.isNotEmpty()
        atlas.visibility=if(showMap)View.VISIBLE else View.GONE
        atlas.removeAllViews()
        val display=if(showMap) drawMap(g,core) else emptyList()
        caption.text=when {
            g.nodes.isEmpty()->"还没有可生成图谱的本机记录"
            dated->"按来源记录日期排序，未标日期的不推断；这不是事件发生日。"
            query.isNotEmpty()->"搜索当前本机资料"
            !showMap->"当前筛选没有节点"
            core!=null->"局部图 · ${core.title}   ｜   点节点看依据"
            else->"图中 ${display.size} 个节点 · 双指缩放，点节点看出处"
        }
        state.text=when{
            dated->"记录时间线  ·  ${rows.size}"
            query.isNotBlank()->"搜索结果  ·  ${rows.size}"
            kind!=null->"${kind!!.label}  ·  ${rows.size}"
            topic!=null->"${topic}  ·  ${rows.size} 项"
            else->"专题与记录  ·  ${rows.size}"
        }
        note.text=when{
            g.warnings.isNotEmpty()->g.warnings.joinToString("；")
            rows.isEmpty() && g.nodes.isEmpty()->"这里不放演示数据。在日记留下记录，或在「认知星图与模型」刷新已有资料，再回来点刷新。"
            rows.isEmpty() && query.isNotBlank()->"没有匹配的记录。试试更短的词，或切换专题。"
            rows.isEmpty() && kind==LifeKnowledgeKind.COCOON->"同一专题至少 3 张已标记卡片，且可核对的链接全部来自同一主机时，才提示来源集中。"
            rows.isEmpty() && kind?.isRed==true->"当前资料没有符合条件的线索，不代表现实中不存在。"
            else->"红色是值得核对的线索，不是对你的定论。仅在本机整理。"
        }
        results.adapter=object:BaseAdapter(){
            override fun getCount()=rows.size
            override fun getItem(i:Int)=rows[i]
            override fun getItemId(i:Int)=i.toLong()
            override fun getView(i:Int,convert:View?,parent:android.view.ViewGroup):View{
                val entry=rows[i];val color=if(entry.kind.isRed)red else mint
                val col=(convert as? LinearLayout)?:LinearLayout(host).apply{
                    orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(7),dp(12),dp(7));background=clickBG(bg,bg)
                    addView(label("",13,muted));addView(label("",16,ink,true).apply{maxLines=2;ellipsize=TextUtils.TruncateAt.END})
                }
                (col.getChildAt(0) as TextView).apply{text=(if(entry.kind.isRed)"!  " else "")+entry.kind.label+"  ·  "+entry.topic+(if(dated)"  ·  "+LifeAtlasProjection.date(entry) else "");setTextColor(color)}
                (col.getChildAt(1) as TextView).text=entry.title
                return col
            }
        }
    }
    private fun drawMap(g:LifeKnowledgeGraph,core:LifeKnowledgeNode?):List<LifeKnowledgeNode>{
        val display=LifeAtlasProjection.select(g,rows,core)
        val ids=display.mapIndexed{i,n->n.id to (i+1)}.toMap()
        val edges=g.edges.mapNotNull{e->val a=ids[e.from];val b=ids[e.to];if(a!=null&&b!=null)a to b else null}
        val stars=display.map{n->
            val c=when{ n.kind.isRed->red; n.kind==LifeKnowledgeKind.TOPIC->mint
                n.kind==LifeKnowledgeKind.CLAIM->Color.rgb(188,165,255);else->Color.rgb(125,189,255)}
            WelfareGraphView.Node(ids.getValue(n.id),n.title,n.topic,n.id==core?.id,false,n.title,c,n.kind.isRed)
        }
        val v=WelfareGraphView(host,stars,stars,explicitRelations=edges,showExplicitOverview=true){i->
            if(i!=null)display.getOrNull(i-1)?.let(::detail)
        }
        v.contentDescription="生活知识关系图，双指缩放，列表包含全部节点和出处"
        val h=host.resources.configuration.screenHeightDp
        atlas.layoutParams=atlas.layoutParams.apply{height=dp(if(h<540)140 else if(h<750)195 else 235)}
        atlas.addView(v,FrameLayout.LayoutParams(-1,-1))
        return display
    }
    private fun openLocalPassage(source:LifeKnowledgeSource){
        val book=source.book?:return;val ln=source.line?:return
        worker.execute{
            val passage=runCatching{
                val name=book.removeSuffix(".txt")
                val raw=DiaryStore(host.applicationContext).read(name)?.draft?:return@runCatching null
                val found=LifeAtlasProjection.localPassage(raw,book,ln,source.locator,source.quote)
                found
            }.getOrNull()
            host.runOnUiThread{
                if(!dialog.isShowing||host.isFinishing||host.isDestroyed)return@runOnUiThread
                if(passage==null){
                    Toast.makeText(host,"原文位置或内容已变化，请先刷新生活知识库。",Toast.LENGTH_LONG).show()
                }else{
                    val chunk=6000
                    val panel=LinearLayout(host).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(12),dp(16),dp(12));setBackgroundColor(bg)}
                    val body=label(passage.second.take(chunk),16).apply{setTextIsSelectable(true)}
                    panel.addView(body)
                    if(passage.second.length>chunk)panel.addView(action("展开本章全文"){body.text=passage.second})
                    android.app.AlertDialog.Builder(host).setTitle(passage.first)
                        .setView(ScrollView(host).apply{addView(panel)}).setPositiveButton("关闭",null).show()
                }
            }
        }
    }
    private fun detail(n:LifeKnowledgeNode){
        val g=data?:return;hideKeyboard()
        selectedDetail?.dismiss()
        val col=LinearLayout(host).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(12),dp(18),dp(16));setBackgroundColor(bg)}
        fun section(s:String){col.addView(label(s,13,mint,true).apply{setPadding(0,dp(16),0,dp(6))})}
        fun body(s:String){if(s.isNotBlank())col.addView(label(s,15).apply{setTextIsSelectable(true);setLineSpacing(dp(2).toFloat(),1f)})}
        col.addView(label((if(n.kind.isRed)"!  " else "")+n.kind.label+"  /  "+n.topic,13,if(n.kind.isRed)red else mint,true))
        col.addView(label(n.title,22,ink,true).apply{setPadding(0,dp(6),0,dp(8))});body(n.summary)
        if(n.nextStep.isNotBlank()){section("可以怎么核对");body(n.nextStep)}
        if(n.sources.isNotEmpty()){
            section("出处  ·  ${n.sources.size}")
            var cursor=0
            lateinit var more:TextView
            fun page(){
                repeat(minOf(6,n.sources.size-cursor)){
                    val source=n.sources[cursor++];val book=source.book;val l=source.line;val rev=source.revision
                    col.addView(label(source.label,15,mint,true).apply{setPadding(0,dp(7),0,dp(2))})
                    val locator=source.locator
                    body(source.quote)
                    if(locator.isNotBlank())col.addView(label(locator,12,muted).apply{setTextIsSelectable(true)})
                    if(book!=null&&l!=null&&rev!=null&&l>0){
                        col.addView(action("查看引用版本的日记"){host.openCognitionDiary(book,rev,l,maxOf(l,source.lineEnd?:l))})
                    } else if(book!=null&&l!=null&&l>0&&rev==null&&source.label=="本机日记"){
                        col.addView(action("打开本机日记原文"){openLocalPassage(source)})
                    }
                    source.url?.let{url->
                        col.addView(action("在浏览器查看来源"){
                            val uri=android.net.Uri.parse(url)
                            if(uri.scheme.equals("https",true)&&uri.host!=null)
                                runCatching{host.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,uri))}
                                    .onFailure{Toast.makeText(host,"没有可打开该链接的浏览器",Toast.LENGTH_SHORT).show()}
                        })
                    }
                }
                more.visibility=if(cursor<n.sources.size)View.VISIBLE else View.GONE
            }
            more=action("再看 6 条出处"){col.removeView(more);page();col.addView(more)}
            page();col.addView(more)
        }
        val byId=g.nodes.associateBy{it.id}
        val neighbors=g.edges.mapNotNull{e->
            when(n.id){e.from->byId[e.to]?.let{e.label to it};e.to->byId[e.from]?.let{e.label to it};else->null}
        }.distinctBy{it.first to it.second.id}
        if(neighbors.isNotEmpty()){
            section("关联  ·  ${neighbors.size}")
            val count=minOf(6,neighbors.size)
            neighbors.take(count).forEach{(relation,node)->col.addView(action(relation+"  ›  "+node.title,if(node.kind.isRed)red else mint){detail(node)})}
            if(neighbors.size>count)col.addView(action("查看全部 ${neighbors.size} 条关联"){
                android.app.AlertDialog.Builder(host).setTitle("关联").setItems(neighbors.map{it.first+"  ›  "+it.second.title}.toTypedArray()){_,i->detail(neighbors[i].second)}.show()
            })
        }
        val frame=ScrollView(host).apply{addView(col)}
        val sheet=android.app.AlertDialog.Builder(host).setView(frame).setNegativeButton("关闭",null)
            .setPositiveButton(if(n.kind==LifeKnowledgeKind.TOPIC)"进入专题" else "图中定位"){_,_->
                kind=null;dated=false;search.setText("")
                topic=if(n.kind==LifeKnowledgeKind.TOPIC)n.topic else null
                anchor=n.id;render()
            }.create()
        sheet.setOnDismissListener{
            (atlas.getChildAt(0) as? WelfareGraphView)?.selectNode(null)
            if(selectedDetail===sheet)selectedDetail=null
        }
        selectedDetail=sheet;sheet.show()
    }
}
