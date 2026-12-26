package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy

/** One native scroll surface, including in two-column mode. Details open above it. */
internal class RecallFeed<T:Any>(
    private val host:Activity, private val id:String, title:String,
    private val kind:(T)->String, private val describe:(T)->Row,
    private val open:(List<T>,Int)->Unit
){
    data class Row(val caption:String,val title:CharSequence,val body:CharSequence,val image:Uri?=null)
    private val prefs=host.getSharedPreferences("recall_layout",0)
    private var grid=prefs.getBoolean(id,false)
    private var all=emptyList<T>()
    private var items=emptyList<T>()
    private var filter:String?=null
    private val dialog=Dialog(host,android.R.style.Theme_Material_NoActionBar)
    private val surface=0xff10161d.toInt()
    private val ink=0xffeef3f8.toInt()
    private val muted=0xffb6c2ce.toInt()
    private val accent=0xff88dfca.toInt()
    private fun dp(n:Int)=(host.resources.displayMetrics.density*n+.5f).toInt()
    private fun shape(color:Int,r:Int)=GradientDrawable().apply{setColor(color);cornerRadius=dp(r).toFloat()}
    private fun line(size:Float,tone:Int=ink)=TextView(host).apply{
        textSize=size;setTextColor(tone);includeFontPadding=false;ellipsize=TextUtils.TruncateAt.END
    }
    private fun bar()=LinearLayout(host).apply{gravity=Gravity.CENTER_VERTICAL}
    private val root=LinearLayout(host).apply{
        orientation=LinearLayout.VERTICAL;setBackgroundColor(surface);setPadding(dp(12),dp(6),dp(12),0)
    }
    private val actions=bar()
    private fun action(parent:LinearLayout,name:String,click:()->Unit)=line(14f,accent).apply{
        text=name;gravity=Gravity.CENTER;minWidth=dp(48);setPadding(dp(8),0,dp(8),0)
        isFocusable=true;setOnClickListener{click()};parent.addView(this,LinearLayout.LayoutParams(-2,dp(46)))
    }
    private val list=RecyclerView(host)
    private val layout=GridLayoutManager(host,if(grid)2 else 1)
    private val status=line(13f,muted)
    private val mode=bar()
    private val one=action(mode,"列表"){switch(false)}
    private val two=action(mode,"宫格"){switch(true)}
    private val source=action(actions,"全部"){choose()}
    private val adapter=Cards()
    val showing get()=dialog.isShowing&&!host.isDestroyed&&!host.isFinishing
    init{
        val top=bar()
        action(top,"‹"){dialog.dismiss()}.apply{contentDescription="返回";textSize=28f}
        top.addView(line(21f).apply{text=title;maxLines=1;setTypeface(typeface,Typeface.BOLD)},LinearLayout.LayoutParams(0,-2,1f))
        top.addView(mode)
        root.addView(top)
        actions.addView(status,LinearLayout.LayoutParams(0,-2,1f))
        root.addView(actions)
        list.layoutManager=layout;list.adapter=adapter;list.itemAnimator=null
        list.isVerticalScrollBarEnabled=true
        list.setPadding(0,0,0,dp(24));list.clipToPadding=false
        root.addView(list,LinearLayout.LayoutParams(-1,0,1f))
        style()
        if(android.os.Build.VERSION.SDK_INT>=35){
            root.setOnApplyWindowInsetsListener{view,insets->
                val bars=insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                view.setPadding(dp(12)+bars.left,dp(6)+bars.top,dp(12)+bars.right,bars.bottom)
                insets
            }
        }
        dialog.setContentView(root)
        dialog.setOnDismissListener{list.adapter=null;items=emptyList();all=emptyList();onClosed?.invoke()}
        dialog.show();dialog.window?.setLayout(-1,-1)
    }
    var onClosed:(()->Unit)?=null
    fun dismiss(){dialog.dismiss()}
    fun extra(name:String,click:()->Unit):TextView=action(actions,name,click)
    fun message(value:String)=line(13f,muted).apply{
        text=value;setPadding(dp(6),dp(4),dp(6),dp(10));root.addView(this,root.indexOfChild(list))
    }
    private fun style(){
        for(v in listOf(one,two)){
            v.isSelected=(v===two)==grid
            v.background=if(v.isSelected)shape(0xff25413f.toInt(),14) else null
            v.setTextColor(if(v.isSelected)accent else muted)
        }
    }
    private fun switch(value:Boolean){
        if(value==grid)return
        val first=layout.findFirstVisibleItemPosition().coerceAtLeast(0)
        grid=value;style();prefs.edit().putBoolean(id,grid).apply()
        layout.spanCount=if(grid)2 else 1
        list.adapter=adapter
        layout.scrollToPositionWithOffset(first,0)
    }
    fun jumpBy(group:(T)->String){
        val starts=linkedMapOf<String,Int>()
        items.forEachIndexed{i,item->starts.putIfAbsent(group(item),i)}
        if(starts.isEmpty())return
        val positions=starts.values.toList()
        val names=starts.keys.mapIndexed{i,k->k+"  ·  "+((positions.getOrNull(i+1)?:items.size)-positions[i])+" 条"}
        AlertDialog.Builder(host).setTitle("跳到年份").setItems(names.toTypedArray()){_,i->
            layout.scrollToPositionWithOffset(positions[i],0)
        }.show()
    }
    fun fromTop(action:(List<T>)->Unit){if(items.isNotEmpty())action(items)}
    fun submit(data:List<T>){
        all=data;filter=null;refresh()
    }
    private fun choose(){
        val counts=all.groupingBy(kind).eachCount()
        val names=counts.keys.toList()
        val labels=listOf("全部  ·  "+all.size)+names.map{it+"  ·  "+counts[it]}
        AlertDialog.Builder(host).setTitle("按来源查看").setItems(labels.toTypedArray()){_,i->
            filter=names.getOrNull(i-1);refresh()
        }.show()
    }
    private fun refresh(){
        items=if(filter==null)all else all.filter{kind(it)==filter}
        source.text=(filter?:"全部")+" ▾";source.isEnabled=all.isNotEmpty()
        status.text=if(items.isEmpty())"暂无匹配记录" else items.size.toString()+" 条"
        list.adapter=adapter;layout.scrollToPositionWithOffset(0,0)
    }
    private inner class Tile(val box:LinearLayout):RecyclerView.ViewHolder(box){
        val caption=line(12f,accent)
        val heading=line(if(grid)15f else 17f)
        val summary=line(if(grid)13f else 15f,muted)
        val image=ImageView(host)
        init{
            val gap=dp(if(grid)4 else 5)
            box.layoutParams=RecyclerView.LayoutParams(-1,-2).apply{setMargins(gap,gap,gap,gap)}
            box.orientation=LinearLayout.VERTICAL;box.background=shape(0xff1b2530.toInt(),16)
            val pad=dp(if(grid)12 else 16)
            box.setPadding(pad,pad,pad,pad)
            caption.maxLines=1;box.addView(caption)
            image.visibility=View.GONE;image.scaleType=ImageView.ScaleType.CENTER_CROP
            image.background=shape(0xff273440.toInt(),10);image.clipToOutline=true
            box.addView(image,LinearLayout.LayoutParams(-1,dp(if(grid)130 else 218)).apply{topMargin=dp(10)})
            heading.maxLines=2;heading.setTypeface(heading.typeface,Typeface.BOLD)
            heading.setPadding(0,dp(8),0,0);box.addView(heading)
            summary.maxLines=if(grid)4 else 6;summary.setLineSpacing(dp(3).toFloat(),1f)
            summary.setPadding(0,dp(6),0,0);box.addView(summary)
            box.isFocusable=true
            val style=host.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
            box.foreground=style.getDrawable(0);style.recycle()
            box.setOnClickListener{
                val i=bindingAdapterPosition
                if(i in items.indices)open(items,i)
            }
        }
    }
    private inner class Cards:RecyclerView.Adapter<RecallFeed<T>.Tile>(){
        override fun getItemCount()=items.size
        override fun getItemViewType(position:Int)=if(grid)1 else 0
        override fun onCreateViewHolder(parent:ViewGroup,viewType:Int)=Tile(LinearLayout(host))
        override fun onBindViewHolder(holder:RecallFeed<T>.Tile,position:Int){
            val row=describe(items[position])
            with(holder){
                caption.text=row.caption
                heading.text=row.title;heading.visibility=if(row.title.isEmpty())View.GONE else View.VISIBLE
                summary.text=row.body;summary.visibility=if(row.body.isEmpty())View.GONE else View.VISIBLE
                val wasPhoto=image.visibility==View.VISIBLE
                image.visibility=if(row.image==null)View.GONE else View.VISIBLE
                if(row.image!=null){
                    Glide.with(host).load(row.image).diskCacheStrategy(DiskCacheStrategy.NONE)
                        .skipMemoryCache(true).centerCrop().error(android.R.drawable.ic_menu_report_image).into(image)
                }else if(wasPhoto)Glide.with(host.applicationContext).clear(image)
            }
        }
        override fun onViewRecycled(holder:RecallFeed<T>.Tile){if(holder.image.visibility==View.VISIBLE)Glide.with(host.applicationContext).clear(holder.image)}
    }
}
