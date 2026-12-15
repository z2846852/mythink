package com.z2846852.mysoul

import ai.onnxruntime.*
import java.io.Closeable
import java.nio.LongBuffer
import java.util.Locale
import kotlin.math.sqrt

/** Local BGE-small-zh-v1.5, Chinese BERT basic/WordPiece segmentation + normalized CLS. */
internal class MeaningEncoder(model: ByteArray, vocabulary: List<String>) : Closeable {
    private val vocab = vocabulary.withIndex().associate { it.value to it.index.toLong() }
    private val env = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use {
        it.setIntraOpNumThreads(2)
        env.createSession(model, it)
    }

    private fun tokenize(text: String): List<Long> {
        val pieces = mutableListOf<Long>()
        for (match in Regex("[a-z0-9]+|[^\\s]").findAll(text.lowercase(Locale.ROOT))) {
            val word = match.value
            var start = 0
            val parts = mutableListOf<Long>()
            while (start < word.length) {
                var end = minOf(word.length, start + 100)
                while (end > start) {
                    val token = (if (start > 0) "##" else "") + word.substring(start, end)
                    val id = vocab[token]
                    if (id != null) { parts.add(id); break }
                    end--
                }
                if (end == start) { parts.clear(); parts.add(vocab.getValue("[UNK]")); break }
                start = end
            }
            pieces.addAll(parts)
        }
        return pieces
    }

    fun embed(text: String): FloatArray {
        val ids = (listOf(vocab.getValue("[CLS]")) + tokenize(text).take(510) + vocab.getValue("[SEP]")).toLongArray()
        fun tensor(data: LongArray) = OnnxTensor.createTensor(env, LongBuffer.wrap(data), longArrayOf(1L, data.size.toLong()))
        tensor(ids).use { input ->
            tensor(LongArray(ids.size) { 1L }).use { mask ->
                tensor(LongArray(ids.size)).use { types ->
                    session.run(mapOf("input_ids" to input, "attention_mask" to mask, "token_type_ids" to types)).use { result ->
                        val vector = FloatArray(512)
                        (result[0] as OnnxTensor).floatBuffer.get(vector)
                        val length = sqrt(vector.sumOf { (it * it).toDouble() }).toFloat()
                        require(length.isFinite() && length > 0)
                        return FloatArray(vector.size) { vector[it] / length }
                    }
                }
            }
        }
    }
    override fun close() = session.close()
}

internal class MeaningIndex {
    // No persistent copy of diary text or vectors. Evict on edit and release with the Activity.
    private val cache = object : LinkedHashMap<String, FloatArray>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?) = size > 12000
    }

    private val periods = listOf(
        Regex("黎明|清晨|早晨|早上|上午|晨光|日出"),
        Regex("午后|中午|下午|正午"),
        Regex("夕阳|落日|黄昏|傍晚|日落|晚霞"),
        Regex("夜里|凌晨|晚上|午夜|晚间|夜晚|深夜|半夜|夜间|夜色|夜景")
    )
    private val cancellation = Regex("取消|放弃|没去|没能|未能|不去|终止|作罢|改期|不再")
    private val negative = Regex("没有|没能|不曾|未能|没去|并非|不是|不想|尚未|没[^有能去]|不着|无法|不成|不了")
    private fun clauseScore(text: String, query: String): Double {
        val requested = periods.filter { it.containsMatchIn(query) }
        if (requested.isNotEmpty() && requested.none { it.containsMatchIn(text) } &&
            periods.any { it.containsMatchIn(text) }) return -0.12
        val asksNegative = cancellation.containsMatchIn(query) || negative.containsMatchIn(query)
        if (asksNegative) return when {
            cancellation.containsMatchIn(text) || negative.containsMatchIn(text) -> 0.0
            cancellation.containsMatchIn(query) || query.startsWith("没有") -> -0.15
            else -> -0.035
        }
        if(cancellation.containsMatchIn(text)) return -0.12
        return if (negative.containsMatchIn(text)) -0.035 else 0.0
    }

    @Synchronized fun <T> rank(entries: List<T>, query: String, describe: (T) -> String,
        encode: (String) -> FloatArray, progress: (Int) -> Unit): List<T> {
        require(query.isNotBlank() && query.length <= 256)
        val needle = encode("为这个句子生成表示以用于检索相关文章："+query)
        val direct = encode(query)
        for(i in needle.indices) needle[i] = (needle[i] + direct[i]) / 2f
        // A matching time of day alone must not stand in for the event.
        val focus = periods.fold(query) { text, re -> re.replace(text, "") }.trim()
        val topic = if (focus.length >= 2 && focus != query) encode(focus) else null
        val seen = hashSetOf<String>()
        val ranked = entries.mapIndexed { i, entry ->
            progress(i)
            val score = describe(entry).windowedSequence(300, 260, true).maxOfOrNull { part ->
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                seen.add(part)
                val v = cache.getOrPut(part) { encode(part) }
                val main = v.indices.sumOf { (v[it] * needle[it]).toDouble() }
                val similarity = if(topic==null) main else {
                    val core = v.indices.sumOf { (v[it] * topic[it]).toDouble() }
                    if(core < 0.38) -1.0 else 0.60 * main + 0.40 * core + 0.02
                }
                similarity + clauseScore(part, query)
            } ?: -1.0
            entry to score
        }
        cache.keys.retainAll(seen)
        val cutoff = maxOf(if(query.length < 2) 0.65 else 0.49, (ranked.maxOfOrNull { it.second } ?: 0.0) - 0.12)
        return ranked.filter { it.second >= cutoff }.sortedByDescending { it.second }.take(20).map { it.first }
    }
}
