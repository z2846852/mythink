package com.z2846852.mysoul

import org.json.JSONObject

internal data class CognitionEvidence(
    val id:String,val book:String,val revision:String,val lineStart:Int,val lineEnd:Int,
    val recorded:String?,val event:String?,val kind:String,val observation:String
)
internal data class CognitionHypothesis(val claim:String,val status:String,val test:String)
internal data class CognitionEvolution(val event:String,val claim:String,val evidence:List<String>)
internal data class CognitionEvidenceModel(
    val id:String,val title:String,val status:String,val observations:List<String>,
    val support:List<String>,val counterevidence:List<String>,
    val hypotheses:List<CognitionHypothesis>,val evolution:List<CognitionEvolution>
)
internal data class CognitionEvidenceDocument(
    val version:Int,val coverage:String,val remaining:String,
    val evidence:Map<String,CognitionEvidence>,val models:List<CognitionEvidenceModel>
){
    companion object {
        const val PATH="data/cognition/model-v2-pilot.json"
        private val books=setOf("回忆录.txt","杂记.txt","梦.txt")
        private val revisionPattern=Regex("[a-f0-9]{40}")
        private fun JSONObject.readOptional(name:String):String? =
            if(isNull(name)) null else getString(name).trim().takeIf{it.isNotEmpty()}
        private fun <T> JSONObject.read(name:String,limit:Int,required:Boolean=true,get:(org.json.JSONArray,Int)->T):List<T>{
            val arr=if(required)getJSONArray(name) else optJSONArray(name)?:return emptyList()
            require(arr.length()<=limit)
            return List(arr.length()){get(arr,it)}
        }
        private fun JSONObject.strings(name:String,limit:Int,required:Boolean=true)=
            read(name,limit,required){arr,i->arr.getString(i).also{require(it.isNotBlank())}}
        fun parse(raw:String):CognitionEvidenceDocument{
            require(raw.toByteArray(Charsets.UTF_8).size<=400_000)
            val doc=JSONObject(raw)
            require(doc.getInt("schema_version")==2)
            val version=doc.getInt("version");require(version>0)
            val evidenceRows=doc.read("evidence",1000){arr,i->
                val row=arr.getJSONObject(i);val id=row.getString("id");val book=row.getString("book")
                val revision=row.getString("revision")
                val first=row.getInt("line_start");val last=row.getInt("line_end");val time=row.optJSONObject("time")
                val observation=row.getString("observation")
                require(id.isNotBlank()&&book in books&&revisionPattern.matches(revision)&&first in 1..1_000_000&&last in first..1_000_000&&observation.isNotBlank())
                CognitionEvidence(id,book,revision,first,last,time?.readOptional("recorded"),
                    time?.readOptional("event"),row.getString("kind"),observation)
            }
            val evidence=evidenceRows.associateBy{it.id}
            require(evidence.size==evidenceRows.size)
            val models=doc.read("models",150){arr,i->
                val row=arr.getJSONObject(i);val id=row.getString("id");val title=row.getString("title")
                require(id.isNotBlank()&&title.isNotBlank())
                val support=row.strings("support",300)
                val counters=row.strings("counterevidence",300)
                val hypotheses=row.read("hypotheses",30,false){a,j->
                    val h=a.getJSONObject(j)
                    CognitionHypothesis(h.getString("claim"),h.getString("status"),h.optString("test"))
                }
                val evolution=row.read("evolution",150,false){a,j->
                    val e=a.getJSONObject(j)
                    CognitionEvolution(e.getString("event"),e.getString("claim"),e.strings("evidence",100,false))
                }
                require((support+counters+evolution.flatMap{it.evidence}).all{it in evidence})
                CognitionEvidenceModel(id,title,row.getString("status"),row.strings("observations",100),support,counters,hypotheses,evolution)
            }
            require(models.isNotEmpty()&&models.map{it.id}.distinct().size==models.size)
            val coverage=doc.optJSONObject("coverage")
            return CognitionEvidenceDocument(version,coverage?.optString("method").orEmpty(),
                coverage?.optString("remaining").orEmpty(),evidence,models)
        }
    }
}
