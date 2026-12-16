package com.yuilittle.bili

internal class DanmakuFilter {
    private var deduplicate = false
    private var words = emptySet<String>()
    private var byInitial = emptyMap<Char, List<String>>()
    private val recent = object : LinkedHashMap<String, Int>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?) = size > 1024
    }

    fun configure(hideDuplicates: Boolean, blocked: Set<String>) {
        if (deduplicate != hideDuplicates) clearHistory()
        deduplicate = hideDuplicates
        if (words != blocked) {
            words = blocked
            byInitial = blocked.filter { it.isNotBlank() }.groupBy { it.first().lowercaseChar() }
        }
    }

    fun blocks(text: String): Boolean {
        if (byInitial.isEmpty()) return false
        for (index in text.indices) {
            val candidates = byInitial[text[index].lowercaseChar()] ?: continue
            for (i in candidates.indices) {
                if (text.startsWith(candidates[i], index, ignoreCase = true)) return true
            }
        }
        return false
    }

    fun isDuplicate(text: String, progressMs: Int): Boolean {
        if (!deduplicate) return false
        val previous = recent[text] ?: return false
        return progressMs - previous in 0 until 10_000
    }

    fun record(text: String, progressMs: Int) {
        if (deduplicate) {
            recent.remove(text)
            recent[text] = progressMs
        }
    }

    fun clearHistory() = recent.clear()
}
