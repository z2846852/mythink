package com.z2846852.mysoul

import kotlin.math.*

/** Deterministic force-directed placement with loose topic anchors. The mobile
 * projection is capped before layout; only supplied (real) edges act as springs. */
internal object LifeOrbitLayout {
    fun place(stars:List<Pair<Int,String>>, links:List<Pair<Int,Int>>):Map<Int,Pair<Float,Float>>{
        if(stars.isEmpty())return emptyMap()
        val sorted=stars.sortedBy { it.first }
        if(sorted.size==1)return mapOf(sorted.first().first to (500f to 310f))
        val groups=sorted.map { it.second }.distinct().sorted()
        val xs=DoubleArray(sorted.size);val ys=DoubleArray(sorted.size)
        val ax=DoubleArray(sorted.size);val ay=DoubleArray(sorted.size)
        val indexes=sorted.mapIndexed { i,v->v.first to i }.toMap()
        val seen=mutableMapOf<String,Int>()
        sorted.forEachIndexed { i,(_,g)->
            val a=2*PI*groups.indexOf(g)/groups.size-PI/2
            ax[i]=500+if(groups.size>1)310*cos(a) else 0.0
            ay[i]=310+if(groups.size>1)180*sin(a) else 0.0
            val j=seen[g]?:0;seen[g]=j+1
            val b=j*2.399963+groups.indexOf(g)*.6;val radius=sqrt(j+1.0)*35
            xs[i]=ax[i]+radius*cos(b);ys[i]=ay[i]+radius*sin(b)
        }
        val edges=links.mapNotNull { (a,b)-> val x=indexes[a]; val y=indexes[b]
            if(x!=null && y!=null && x!=y) minOf(x,y) to maxOf(x,y) else null }.distinct()
        repeat(48){ step->
            val dx=DoubleArray(xs.size){(ax[it]-xs[it])*.035}
            val dy=DoubleArray(ys.size){(ay[it]-ys[it])*.035}
            for (i in xs.indices) for(j in 0 until i){
                val vx=xs[i]-xs[j];val vy=ys[i]-ys[j];val len=hypot(vx,vy).coerceAtLeast(1.0)
                val force=(4600/(len*len)+max(0.0,105-len)*.12).coerceAtMost(20.0)
                dx[i]+=vx/len*force;dy[i]+=vy/len*force;dx[j]-=vx/len*force;dy[j]-=vy/len*force
            }
            for((i,j) in edges){
                val vx=xs[j]-xs[i];val vy=ys[j]-ys[i];val len=hypot(vx,vy).coerceAtLeast(1.0)
                val force=(len-125)*.038
                dx[i]+=vx/len*force;dy[i]+=vy/len*force;dx[j]-=vx/len*force;dy[j]-=vy/len*force
            }
            val pace=1.0-step*.012
            for(i in xs.indices){
                xs[i]=(xs[i]+dx[i].coerceIn(-18.0,18.0)*pace).coerceIn(42.0,958.0)
                ys[i]=(ys[i]+dy[i].coerceIn(-16.0,16.0)*pace).coerceIn(48.0,550.0)
            }
        }
        return sorted.indices.associate{sorted[it].first to (xs[it].toFloat() to ys[it].toFloat())}
    }
}
