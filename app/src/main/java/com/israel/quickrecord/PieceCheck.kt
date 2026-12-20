package com.israel.quickrecord

/**
 * Compares the files on the phone with what an evidence record says was
 * recorded. Pure logic, no Android calls, so it can be tested.
 */
object PieceCheck {

    /** One piece as the evidence record lists it. */
    data class Recorded(
        val index: Int,
        val file: String,
        val originalFile: String,
        val sha256: String?,
        val previousSha256: String?,
    )

    /** One file that is on the phone now. */
    data class Present(val name: String, val index: Int)

    class Match(
        /** File name on the phone to its entry in the record. Files the record doesn't know are left out. */
        val entries: Map<String, Recorded>,
        /** In the record, but no longer on the phone. */
        val missing: List<Recorded>,
    )

    /** Pairs files with record entries: by name, then by the original name, then by piece number. */
    fun match(present: List<Present>, recorded: List<Recorded>): Match {
        val files = present.toMutableList()
        val left = recorded.toMutableList()
        val found = LinkedHashMap<String, Recorded>()
        fun pass(same: (Present, Recorded) -> Boolean) {
            val it = files.iterator()
            while (it.hasNext()) {
                val p = it.next()
                val r = left.firstOrNull { r -> same(p, r) } ?: continue
                found[p.name] = r
                left.remove(r)
                it.remove()
            }
        }
        pass { p, r -> p.name == r.file }
        pass { p, r -> p.name == r.originalFile }
        pass { p, r -> p.index == r.index }
        return Match(found, left)
    }

    /**
     * Each entry must name the fingerprint of the one before it. Returns the
     * number of the first piece where that isn't so, or null if all is well.
     */
    fun brokenChainAt(recorded: List<Recorded>): Int? {
        var before: String? = null
        for (r in recorded) {
            if (r.previousSha256 != before) return r.index
            before = r.sha256
        }
        return null
    }
}
