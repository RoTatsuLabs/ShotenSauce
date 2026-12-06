package org.koitharu.kotatsu.mtl.ai

/**
 * Assembling a read line from token ids.
 *
 * The prefill's logits are the first text token and the decode loop produces
 * the second and later ones, so the first id has to be prepended. Appending
 * only the decode output silently dropped one or two characters from the head
 * of every line; the rule lives here so a JVM test can pin it.
 */
internal object OcrText {

    /** First token, then the decoded ones, up to the first EOS or PAD. */
    fun ids(first: Int, decoded: List<Int>, eos: Int, pad: Int): List<Int> {
        val ids = ArrayList<Int>(decoded.size + 1)
        ids += first
        ids += decoded
        return ids.takeWhile { it != eos && it != pad }
    }

    /** The vocabulary pieces for [ids], in order. */
    fun pieces(vocabulary: List<String>, first: Int, decoded: List<Int>, eos: Int, pad: Int): List<String> =
        ids(first, decoded, eos, pad).map { vocabulary.getOrNull(it).orEmpty() }
}
