package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.text.Editable
import android.text.TextWatcher
import android.widget.*

internal class GalleryModelTags(private val host:Activity){
    data class Tag(val id:Int,val english:String,val chinese:String){
        fun matches(query:String)= query.isBlank()||english.contains(query,true)||chinese.contains(query,true)||id.toString()==query
        fun caption()=if(chinese.isBlank())english else "$chinese · $english"
    }
    private val prefs=host.getSharedPreferences("gallery_model_tag_order",Activity.MODE_PRIVATE)
    val tags by lazy{
        host.assets.open("gallery-model-labels.tsv").bufferedReader().useLines{ lines->
            lines.mapNotNull{line->
                val parts=line.split('\t',limit=3)
                parts.getOrNull(0)?.toIntOrNull()?.let{Tag(it,parts.getOrElse(1){""},parts.getOrElse(2){""})}
            }.toList()
        }
    }
    fun caption(id:Int)=tags.firstOrNull{it.id==id}?.caption()
    fun open(counts:Map<Int,Int>,choose:(Int?)->Unit){
        val panel=LinearLayout(host).apply{orientation=LinearLayout.VERTICAL}
        val search=EditText(host).apply{setSingleLine(true);hint="搜索标签（中文或英文）"}
        val help=TextView(host).apply{text="点击筛图 · 长按可置顶、置底"}
        val list=ListView(host)
        panel.addView(search);panel.addView(help);panel.addView(list,LinearLayout.LayoutParams(-1,0,1f))
        val height=(host.resources.displayMetrics.heightPixels*0.64).toInt()
        val frame=FrameLayout(host).apply{addView(panel,FrameLayout.LayoutParams(-1,height))}
        val d=AlertDialog.Builder(host).setTitle("本地图像标签 · "+tags.size)
            .setView(frame).setPositiveButton("关闭",null).setNeutralButton("清除标签筛选"){_,_->choose(null)}.create()
        var shown=emptyList<Tag>()
        fun render(){
            val term=search.text.toString().trim()
            shown=tags.filter{it.matches(term)}.sortedWith(compareBy<Tag>{prefs.getInt(it.id.toString(),0)}.thenBy{it.english.lowercase()})
            list.adapter=ArrayAdapter(host,android.R.layout.simple_list_item_1,shown.map{
                val marker=when(prefs.getInt(it.id.toString(),0)){-1->"↑ ";1->"↓ ";else->""}
                marker+it.caption()+"   "+(counts[it.id]?:0)
            })
        }
        list.setOnItemClickListener{_,_,pos,_->shown.getOrNull(pos)?.let{d.dismiss();choose(it.id)}}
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
        render();d.show()
    }
}
