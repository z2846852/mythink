package com.z2846852.mysoul

import android.content.Context
import android.util.AtomicFile
import java.io.File

/** Read-only: never pulls data from a server and never seeds real graphs with demo content. */
internal object LifeKnowledgeLocal {
    fun load(context:Context):LifeKnowledgeGraph {
        val app=context.applicationContext
        val warnings=mutableListOf<String>()
        fun <T> read(label:String,fallback:T,op:()->T):T=try{op()}catch(e:Exception){
            warnings.add(label+"未能读取；未据此判断你缺少知识。");fallback
        }
        fun cached(name:String):String? {
            val f=File(app.noBackupFilesDir,name)
            if(!f.exists()&&!File(f.path+".bak").exists())return null
            return String(AtomicFile(f).readFully(),Charsets.UTF_8)
        }
        val diary=DiaryStore(app)
        val books=read("日记",emptyList()){diary.books()}
        val jots=read("碎碎念",emptyList()){diary.jots()}
        val cognition=read("认知模型",null as CognitionEvidenceDocument?){cached("cognition-evidence-v2.json")?.let(CognitionEvidenceDocument::parse)}
        val legacy=if(cognition!=null)null else read("旧版认知资料",null as CognitionGraphDocument?){cached("cognition-graph.json")?.let(CognitionGraphDocument::parse)}
        val monthly=MonthlyReviewStore(app)
        val months=read("月度清单",emptyList()){monthly.months()}
        val reviews=months.mapNotNull{m->read("月度复盘 "+m,null as org.json.JSONObject?){monthly.read(m)}}
        val hp=app.getSharedPreferences("horizon_notes",Context.MODE_PRIVATE)
        val notes=read("本机茧房笔记",emptyList()){hp.getString("notes",null)?.let(HorizonNotes::decode).orEmpty()}
        val events=read("本机茧房反应",emptyList()){HorizonLocal(app).state().events}
        // catalog() falls back to a shipped example deck; deliberately do not use it.
        val catalog=read("已下载的茧房资料",emptyList()){hp.getString("facts_catalog_v1",null)?.let(HorizonFacts::parse).orEmpty()}
        val g=LifeKnowledgeEngine.build(books,jots,cognition,reviews,catalog,events,notes,legacy)
        return g.copy(warnings=(warnings+g.warnings).distinct())
    }
}
