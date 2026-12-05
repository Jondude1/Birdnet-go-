package com.jondude1.birdnetgo.data

import android.content.Context
import java.util.Locale

data class LangOption(val code: String, val name: String)

/**
 * BirdNET v2.4 label files: one line per class, "Scientific name_Common name".
 * Scientific names are identical across languages; only the common names change.
 */
class LabelStore(private val context: Context, private val prefs: Prefs) {

    val sci: Array<String>
    val isBird: BooleanArray
    private val indexBySci: Map<String, Int>

    @Volatile private var common: Array<String>
    @Volatile private var commonBySci: Map<String, String> = emptyMap()
    @Volatile private var loadedLang: String = ""

    init {
        val base = readLabels("en_us") ?: error("English label file is missing from the app")
        sci = Array(base.size) { parse(base[it]).first }
        isBird = BooleanArray(base.size) { isBirdLabel(sci[it]) }
        indexBySci = sci.withIndex().associate { it.value to it.index }
        common = Array(base.size) { parse(base[it]).second }
        commonBySci = buildMap(base.size) { for (i in sci.indices) put(sci[i], common[i]) }
        loadedLang = "en_us"
        reloadIfNeeded()
    }

    val size: Int get() = sci.size

    fun commonName(i: Int): String = common[i]

    fun commonFor(scientific: String): String = commonBySci[scientific] ?: scientific

    fun indexOf(scientific: String): Int = indexBySci[scientific] ?: -1

    /** Re-reads the label file when the language setting changed. */
    @Synchronized
    fun reloadIfNeeded() {
        val want = prefs.value.language
        if (want == loadedLang) return
        val lines = readLabels(want)
        if (lines == null || lines.size != sci.size) return
        val names = Array(lines.size) { parse(lines[it]).second }
        common = names
        commonBySci = buildMap(names.size) { for (i in sci.indices) put(sci[i], names[i]) }
        loadedLang = want
    }

    fun available(): List<LangOption> {
        val files = context.assets.list("labels") ?: return emptyList()
        return files.mapNotNull { f ->
            val m = FILE_RE.matchEntire(f) ?: return@mapNotNull null
            val code = m.groupValues[1]
            val tag = code.replace('_', '-')
            val loc = Locale.forLanguageTag(tag)
            val name = loc.getDisplayName(loc).replaceFirstChar { it.uppercase(loc) }.ifBlank { code }
            LangOption(code, name)
        }.sortedBy { it.name.lowercase() }
    }

    private fun readLabels(lang: String): List<String>? = try {
        context.assets.open("labels/BirdNET_GLOBAL_6K_V2.4_Labels_$lang.txt").bufferedReader(Charsets.UTF_8).use { r ->
            r.readLines().filter { it.isNotBlank() }
        }
    } catch (_: Exception) {
        null
    }

    companion object {
        private val FILE_RE = Regex("BirdNET_GLOBAL_6K_V2\\.4_Labels_(.+)\\.txt")

        fun parse(line: String): Pair<String, String> {
            val cut = line.indexOf('_')
            return if (cut < 0) line.trim() to line.trim()
            else line.substring(0, cut).trim() to line.substring(cut + 1).trim()
        }

        /**
         * The model also knows non-bird classes (Dog, Engine, Siren, Human vocal ...). They never have a
         * two-part scientific name, so that is the filter.
         */
        fun isBirdLabel(scientific: String): Boolean =
            scientific.contains(' ') && !scientific.startsWith("Human")
    }
}
