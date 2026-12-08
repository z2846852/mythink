package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.text.Editable
import android.text.TextWatcher
import android.widget.*

internal object GalleryTagOrder {
    enum class Mode { FREQUENT, MATCHES, ALPHABETICAL }
    data class Rank(val pin:Int,val usage:Int,val matches:Int,val english:String)
    fun comparator(mode:Mode):Comparator<Rank> = compareBy<Rank>{it.pin}.then(
        when(mode){
            Mode.FREQUENT->compareByDescending<Rank>{it.usage}.thenByDescending{it.matches}
            Mode.MATCHES->compareByDescending<Rank>{it.matches}.thenByDescending{it.usage}
            Mode.ALPHABETICAL->compareBy<Rank>{it.english.lowercase(java.util.Locale.ROOT)}
        }
    ).thenBy{it.english.lowercase(java.util.Locale.ROOT)}
}

internal class GalleryModelTags(private val host:Activity){
    data class Tag(val id:Int,val english:String,val chinese:String){
        fun matches(query:String)=query.isBlank()||english.contains(query,true)||chinese.contains(query,true)||id.toString()==query
        fun caption()="$chinese · $english"
    }
    private val prefs=host.getSharedPreferences("gallery_model_tag_order",Activity.MODE_PRIVATE)
    private val tags by lazy{
        host.assets.open("gallery-model-labels.tsv").bufferedReader().useLines{ lines->
            lines.mapNotNull{line->
                val parts=line.split('\t',limit=3)
                parts.getOrNull(0)?.toIntOrNull()?.let{Tag(it,parts.getOrElse(1){""},parts.getOrElse(2){""})}
            }.toList()
        }
    }
    private var live:(()->Unit)?=null
    fun refresh(){live?.invoke()}
    fun caption(id:Int)=tags.firstOrNull{it.id==id}?.caption()
    fun open(counts:()->Map<Int,Int>,progress:()->GalleryLabelFilter.Progress,choose:(Int?)->Unit){
        if(live!=null)return
        val panel=LinearLayout(host).apply{orientation=LinearLayout.VERTICAL;setPadding(8,0,8,0)}
        val search=EditText(host).apply{setSingleLine(true);hint="搜中文或英文标签"}
        val sort=Spinner(host).apply{
            adapter=ArrayAdapter(host,android.R.layout.simple_spinner_dropdown_item,listOf("按常用","按匹配数量","按英文名"))
            contentDescription="标签排序"
            setSelection(prefs.getInt("sort",0).coerceIn(0,2))
        }
        val info=TextView(host)
        val bar=ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal)
        val list=ListView(host)
        panel.addView(search);panel.addView(sort);panel.addView(info);panel.addView(bar,LinearLayout.LayoutParams(-1,16))
        panel.addView(list,LinearLayout.LayoutParams(-1,0,1f))
        val height=(host.resources.displayMetrics.heightPixels*0.66).toInt()
        val frame=FrameLayout(host).apply{addView(panel,FrameLayout.LayoutParams(-1,height))}
        val d=AlertDialog.Builder(host).setTitle("标签 · "+tags.size)
            .setView(frame).setPositiveButton("关闭",null).setNeutralButton("清除标签"){_,_->choose(null)}.create()
        var shown=emptyList<Tag>()
        fun render(){
            val term=search.text.toString().trim();val amounts=counts();val report=progress()
            val mode=GalleryTagOrder.Mode.values()[sort.selectedItemPosition.coerceIn(0,2)]
            val comp=GalleryTagOrder.comparator(mode)
            shown=tags.filter{it.matches(term)}.map{tag->tag to GalleryTagOrder.Rank(prefs.getInt(tag.id.toString(),0),
                prefs.getInt("used/"+tag.id,0),amounts[tag.id]?:0,tag.english)}.sortedWith{a,b->comp.compare(a.second,b.second)}.map{it.first}
            val index=list.firstVisiblePosition.coerceAtLeast(0);val offset=list.getChildAt(0)?.top?:0
            list.adapter=ArrayAdapter(host,android.R.layout.simple_list_item_1,shown.map{
                val marker=when(prefs.getInt(it.id.toString(),0)){-1->"↑ ";1->"↓ ";else->""}
                marker+it.caption()+"  ·  "+(amounts[it.id]?:0)
            })
            if(shown.isNotEmpty())list.setSelectionFromTop(index.coerceAtMost(shown.lastIndex),offset)
            val state=when{report.running->"扫描中";report.done<report.total->"已暂停";report.total>0->"扫描完成";else->"没有可扫描照片"}
            info.text="长按标签可置顶或置底。"+state+" "+report.done+"/"+report.total+
                (if(report.failed>0)"，"+report.failed+" 张未读" else "")
            bar.max=report.total.coerceAtLeast(1);bar.progress=report.done
        }
        list.setOnItemClickListener{_,_,pos,_->shown.getOrNull(pos)?.let{
            val k="used/"+it.id
            prefs.edit().putInt(k,prefs.getInt(k,0).coerceAtMost(100000)+1).apply()
            d.dismiss();choose(it.id)
        }}
        list.setOnItemLongClickListener{_,_,pos,_->
            val entry=shown.getOrNull(pos)?:return@setOnItemLongClickListener false
            AlertDialog.Builder(host).setTitle(entry.caption()).setItems(arrayOf("置顶","置底","恢复默认")){_,option->
                prefs.edit().putInt(entry.id.toString(),listOf(-1,1,0)[option]).apply();render()
            }.show()
            true
        }
        search.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int)=Unit
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){render()}
            override fun afterTextChanged(s:Editable?)=Unit
        })
        sort.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onNothingSelected(parent:AdapterView<*>?){}
            override fun onItemSelected(parent:AdapterView<*>?,view:android.view.View?,position:Int,id:Long){
                prefs.edit().putInt("sort",position).apply();render()
            }
        }
        live=::render
        d.setOnDismissListener{live=null}
        render();d.show()
    }
}
