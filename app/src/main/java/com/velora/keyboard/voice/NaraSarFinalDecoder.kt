/*
 * SPDX-License-Identifier: Apache-2.0
 * Adapted from Nara SAR sar_decoder.py and sar_syllables.py.
 * Copyright 2026 Nara contributors. Kotlin port modifications Copyright 2026 VELORA contributors.
 * Upstream: https://huggingface.co/YeeNyunn/nara-sar
 */
package com.velora.keyboard.voice

import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

internal class NaraSarFinalDecoder(modelDir: File) : AutoCloseable {
    private val idToChar = HashMap<Int, String>()
    private val lm = BinaryLanguageModel(File(modelDir, "language.lm"))
    private val gate = BurmeseSyllableConstraint()

    init {
        val meta = JSONObject(File(modelDir, "sar.json").readText(Charsets.UTF_8))
        check(meta.optString("checkpoint") == "run3-step_6000" &&
            meta.optInt("sampleRate") == 16000 && meta.optInt("blankId") == 0 &&
            meta.optInt("vocabSize") == 9865 && meta.optInt("beam") == 16 &&
            meta.optInt("topk") == 10 && meta.optDouble("alpha") == 0.6 &&
            meta.optInt("beta") == 0) { "Nara SAR configuration mismatch" }
        val chars = meta.getJSONObject("id2char")
        val keys = chars.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            idToChar[key.toInt()] = chars.getString(key)
        }
        check(idToChar.size > 9000) { "Incomplete Nara SAR vocabulary" }
    }

    fun decode(logits: Array<FloatArray>): String {
        data class Beam(var pb: Double, var pnb: Double, var score: Double,
                        var lmState: List<Int>, var syllableState: Set<Pair<String, Boolean>>)
        fun add(a: Double, b: Double): Double {
            if (a == Double.NEGATIVE_INFINITY) return b
            if (b == Double.NEGATIVE_INFINITY) return a
            val h = max(a, b)
            return h + ln(exp(a - h) + exp(b - h))
        }
        var beams = linkedMapOf("" to Beam(0.0, Double.NEGATIVE_INFINITY, 0.0, listOf(lm.bos), gate.start()))
        for (row in logits) {
            require(row.size == 9865) { "Nara acoustic vocabulary mismatch" }
            val ids = row.indices.sortedWith(compareByDescending<Int> { row[it] }.thenBy { it }).take(10)
            val frameShift = row[ids[0]].toDouble()
            val next = HashMap<String, Beam>()
            fun item(prefix: String) = next.getOrPut(prefix) {
                Beam(Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, 0.0, emptyList(), emptySet())
            }
            for ((prefix, beam) in beams) {
                val total = add(beam.pb, beam.pnb)
                val last = prefix.lastOrNull()?.toString()
                for (id in ids) {
                    val lp = row[id].toDouble() - frameShift
                    if (id == 0) {
                        val dest = item(prefix)
                        dest.pb = add(dest.pb, total + lp)
                        dest.score = beam.score
                        dest.lmState = beam.lmState
                        dest.syllableState = beam.syllableState
                        continue
                    }
                    val ch = idToChar[id] ?: continue
                    val nextGate = gate.step(beam.syllableState, ch) ?: continue
                    if (ch == last) {
                        val dest = item(prefix)
                        dest.pnb = add(dest.pnb, beam.pnb + lp)
                        dest.score = beam.score
                        dest.lmState = beam.lmState
                        dest.syllableState = beam.syllableState
                    }
                    val probability = if (ch == last) beam.pb + lp else total + lp
                    val dest = item(prefix + ch)
                    dest.pnb = add(dest.pnb, probability)
                    val advance = lm.advance(beam.lmState, ch)
                    dest.score = beam.score + advance.first
                    dest.lmState = advance.second
                    dest.syllableState = nextGate
                }
            }
            check(next.isNotEmpty()) { "Nara SAR decoder has no legal beam" }
            beams = next.entries.sortedByDescending {
                add(it.value.pb, it.value.pnb) + 0.6 * it.value.score
            }.take(16).associateTo(linkedMapOf()) { it.key to it.value }
        }
        val legal = beams.filterValues { gate.canFinish(it.syllableState) }.ifEmpty { beams }
        return legal.maxByOrNull {
            add(it.value.pb, it.value.pnb) + 0.6 * it.value.score
        }?.key?.trim().orEmpty()
    }

    override fun close() = lm.close()

    private class BinaryLanguageModel(file: File) : AutoCloseable {
        private val raf = RandomAccessFile(file, "r")
        private val channel = raf.channel
        private val data = channel.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, channel.size())
            .order(ByteOrder.LITTLE_ENDIAN)
        private val start: Int
        private val keyWidth: Int
        private val blocks: List<Pair<Int, Int>>
        private val vocab = HashMap<String, Int>()
        val bos: Int
        private val unknown: Int

        init {
            val magic = ByteArray(8)
            data.duplicate().get(magic)
            check(String(magic, Charsets.US_ASCII) == "NARALM01") { "Invalid Nara language model" }
            val headerLength = data.getInt(8)
            val headerBytes = ByteArray(headerLength)
            val headerView = data.duplicate()
            headerView.position(12)
            headerView.get(headerBytes)
            val header = JSONObject(String(headerBytes, Charsets.UTF_8))
            start = 12 + headerLength
            keyWidth = header.getInt("keyWidth")
            val words = header.getJSONArray("vocab")
            for (i in 0 until words.length()) vocab[words.getString(i)] = i
            unknown = vocab["<unk>"] ?: error("Nara LM missing <unk>")
            bos = vocab["<s>"] ?: error("Nara LM missing <s>")
            val raw = header.getJSONArray("blocks")
            blocks = (0 until raw.length()).map {
                val b = raw.getJSONObject(it)
                b.getInt("offset") to b.getInt("count")
            }
        }

        fun advance(state: List<Int>, char: String): Pair<Double, List<Int>> {
            val id = vocab[if (char == " ") "▁" else char] ?: unknown
            var history = state
            var backoff = 0.0
            while (true) {
                val found = lookup(history + id)
                if (found != null) return (backoff + found.first) to (state + id).takeLast(5)
                check(history.isNotEmpty()) { "Nara LM unigram missing" }
                lookup(history)?.let { backoff += it.second }
                history = history.drop(1)
            }
        }

        private fun lookup(ids: List<Int>): Pair<Float, Float>? {
            if (ids.isEmpty() || ids.size > blocks.size) return null
            val (offset, count) = blocks[ids.size - 1]
            val key = ByteArray(ids.size * keyWidth)
            var pos = 0
            for (id in ids) for (shift in keyWidth - 1 downTo 0) {
                key[pos++] = ((id ushr (shift * 8)) and 255).toByte()
            }
            val recordSize = key.size + 8
            var low = 0
            var high = count
            while (low < high) {
                val mid = (low + high) ushr 1
                val view = data.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                view.position(start + offset + mid * recordSize)
                var cmp = 0
                for (i in key.indices) {
                    val a = view.get().toInt() and 255
                    val b = key[i].toInt() and 255
                    if (a != b) { cmp = a.compareTo(b); break }
                }
                when {
                    cmp < 0 -> low = mid + 1
                    cmp > 0 -> high = mid
                    else -> return view.float to view.float
                }
            }
            return null
        }

        override fun close() {
            channel.close()
            raf.close()
        }
    }

    private class BurmeseSyllableConstraint {
        private val onset = Regex("^[က-အဣ-ဪ၌၍၎၏ဿၐ-ၙ]")
        private val policed = Regex("^[က-အဣ-ဪ၌၍၎၏ဿၐ-ၙါ-ှ]")
        private val double = Regex("([ါာိီုူေဲံ့းျြွှ်္])\\1")
        private val pileup = Regex("[ုူ]{2,}|[ိီ]{2,}|[ာါ]{2,}|[ေဲ]{2,}")
        private val asatPattern = Regex("(?:[က-အဿၐ-ၙဣ-ဪ][ျြွှ]*|[ာါ])[့း]?်")
        private val medialOrder = Regex("ျ?ြ?ွ?ှ?")
        private val noNucleus = Regex("^[က-အဣ-ဪ၌၍၎၏ဿၐ-ၙ][ျြွှ]*်[့း]?$")
        private val afterAsat = Regex("်[က-အဣ-ဪ၌၍၎၏ဿၐ-ၙ]")
        private val resetChars = " \t\n\r\u00a0\u200b။၊"

        fun start() = setOf("" to true)

        fun step(states: Set<Pair<String, Boolean>>, ch: String): Set<Pair<String, Boolean>>? {
            if (!policed.matches(ch)) {
                if (states.none { it.first.isEmpty() || done(it.first, it.second) }) return null
                return setOf("" to (ch.length == 1 && resetChars.contains(ch[0])))
            }
            val next = HashSet<Pair<String, Boolean>>()
            for ((buffer, initial) in states) {
                val grown = buffer + ch
                if (feasible(grown)) next.add(grown to initial)
                val nextInitial = if (buffer.isEmpty()) initial else false
                if ((buffer.isEmpty() || done(buffer, initial)) && feasible(ch)) next.add(ch to nextInitial)
            }
            return next.takeIf { it.isNotEmpty() }
        }

        fun canFinish(states: Set<Pair<String, Boolean>>) =
            states.any { it.first.isEmpty() || done(it.first, it.second) }

        private fun feasible(s: String) = s.length <= 10 && marksOk(s) &&
            asatOk(s) && onset.containsMatchIn(s)

        private fun done(s: String, initial: Boolean) = s.isNotEmpty() && s.length <= 10 &&
            !s.endsWith("္") && marksOk(s) && asatOk(s) && !(initial && noNucleus.matches(s))

        private fun marksOk(s: String): Boolean {
            if (double.containsMatchIn(s) || pileup.containsMatchIn(s) ||
                afterAsat.containsMatchIn(s) || s.count { it == '်' } > 2) return false
            val medials = s.filter { it in "ျြွှ" }
            return medials.isEmpty() || medialOrder.matches(medials)
        }

        private fun asatOk(s: String): Boolean {
            for (i in s.indices) if (s[i] == '်' &&
                !asatPattern.containsMatchIn(s.substring(0, i + 1))) return false
            return true
        }
    }
}
