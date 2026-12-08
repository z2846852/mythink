package com.z2846852.mysoul

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabel
import com.google.mlkit.vision.label.ImageLabeler
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import java.util.concurrent.TimeUnit

/** Shared local model and versioned cache for direct gallery filters and batch meals. */
internal class GalleryVisualIndex(context:Context):SQLiteOpenHelper(context.applicationContext,"gallery-image-labels-17.0.9.db",null,1){
    data class Result(val food:Float,val labels:Set<Int>)
    override fun onCreate(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE scores(key TEXT PRIMARY KEY, score REAL NOT NULL, labels TEXT NOT NULL)")
    }
    override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int)=Unit
    fun read(key:String):Result?=readableDatabase.rawQuery("SELECT score,labels FROM scores WHERE key=?",arrayOf(key)).use { q ->
        if(q.moveToFirst())Result(q.getFloat(0),q.getString(1).split(',').mapNotNull(String::toIntOrNull).toSet()) else null
    }
    fun put(key:String,result:Result){
        writableDatabase.execSQL("INSERT OR REPLACE INTO scores VALUES(?,?,?)",arrayOf(key,result.food,result.labels.joinToString(",")))
    }
    class Session:AutoCloseable{
        private var labeler:ImageLabeler?=null
        fun scan(thumb:Bitmap, screenshot:Boolean):Result {
            val active=labeler ?: ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.42f).build()).also{labeler=it}
            val labels:List<ImageLabel> = Tasks.await(active.process(InputImage.fromBitmap(thumb,0)),12,TimeUnit.SECONDS)
            thumb.recycle()
            return Result(GalleryMealCandidates.score(labels.map{it.text to it.confidence},screenshot),labels.map{it.index}.toSet())
        }
        override fun close(){labeler?.close();labeler=null}
    }
}
