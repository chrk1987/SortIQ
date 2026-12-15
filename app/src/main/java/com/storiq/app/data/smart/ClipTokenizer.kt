package com.storiq.app.data.smart

import org.json.JSONObject
import java.text.Normalizer

/**
 * CLIP's text tokenizer (byte-level BPE, as in the model's tokenizer.json): turns a search such as
 * "red saree" into the numbers the text model reads.
 */
class ClipTokenizer(private val vocab: Map<String, Int>, merges: List<String>) {
  private val ranks: Map<Pair<String, String>, Int> =
    merges.withIndex().associate { (i, m) -> m.substringBefore(' ') to m.substringAfter(' ') to i }
  private val cache = HashMap<String, List<String>>()

  fun encode(text: String, maxLen: Int = MAX_LEN): LongArray {
    val norm = Normalizer.normalize(text, Normalizer.Form.NFC).replace(SPACES, " ").lowercase()
    val ids = ArrayList<Long>()
    ids += BOS.toLong()
    PIECES.findAll(norm).forEach { m ->
      val word = m.value.toByteArray(Charsets.UTF_8).joinToString("") { BYTE_TO_CHAR[it.toInt() and 0xff].toString() }
      bpe(word).forEach { t -> ids += (vocab[t] ?: EOS).toLong() }
    }
    if (ids.size > maxLen - 1) while (ids.size > maxLen - 1) ids.removeAt(ids.size - 1)
    ids += EOS.toLong()
    return ids.toLongArray()
  }

  private fun bpe(word: String): List<String> = cache.getOrPut(word) {
    if (word.isEmpty()) return@getOrPut emptyList()
    val parts = word.map { it.toString() }.toMutableList()
    parts[parts.size - 1] = parts.last() + "</w>"
    while (parts.size > 1) {
      var best = -1
      var bestRank = Int.MAX_VALUE
      for (i in 0 until parts.size - 1) {
        val r = ranks[parts[i] to parts[i + 1]] ?: continue
        if (r < bestRank) { bestRank = r; best = i }
      }
      if (best < 0) break
      val a = parts[best]
      val b = parts[best + 1]
      // Merge every occurrence of this pair, left to right.
      val merged = ArrayList<String>(parts.size)
      var i = 0
      while (i < parts.size) {
        if (i < parts.size - 1 && parts[i] == a && parts[i + 1] == b) { merged += a + b; i += 2 } else { merged += parts[i]; i++ }
      }
      parts.clear(); parts.addAll(merged)
    }
    parts
  }

  companion object {
    const val BOS = 49406
    const val EOS = 49407
    const val MAX_LEN = 77
    private val SPACES = Regex("\\s+")
    private val PIECES = Regex("""<\|startoftext\|>|<\|endoftext\|>|'s|'t|'re|'ve|'m|'ll|'d|[\p{L}]+|[\p{N}]|[^\s\p{L}\p{N}]+""")

    /** GPT-2's byte → printable character table. */
    private val BYTE_TO_CHAR: CharArray = run {
      val bs = ArrayList<Int>()
      bs += ('!'.code..'~'.code); bs += ('¡'.code..'¬'.code); bs += ('®'.code..'ÿ'.code)
      val cs = bs.toMutableList()
      var n = 0
      for (b in 0 until 256) if (b !in bs) { bs += b; cs += 256 + n; n++ }
      val table = CharArray(256)
      bs.forEachIndexed { i, b -> table[b] = cs[i].toChar() }
      table
    }

    fun parse(json: String): ClipTokenizer {
      val model = JSONObject(json).getJSONObject("model")
      val v = model.getJSONObject("vocab")
      val vocab = HashMap<String, Int>(v.length() * 2)
      v.keys().forEach { k -> vocab[k] = v.getInt(k) }
      val m = model.getJSONArray("merges")
      val merges = List(m.length()) { i ->
        when (val e = m.get(i)) {
          is String -> e
          is org.json.JSONArray -> e.getString(0) + " " + e.getString(1)
          else -> e.toString()
        }
      }
      return ClipTokenizer(vocab, merges)
    }
  }
}
