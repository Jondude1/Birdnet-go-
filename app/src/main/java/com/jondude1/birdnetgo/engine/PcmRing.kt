package com.jondude1.birdnetgo.engine

/**
 * Fixed-size ring of 16-bit mono samples. Positions are absolute sample counters (never wrap), so a
 * caller can ask for "the 3 s that ended at sample N" and learn whether it is still available.
 */
class PcmRing(private val capacity: Int) {
    private val buf = ShortArray(capacity)
    private var written = 0L

    val total: Long @Synchronized get() = written

    @Synchronized
    fun write(src: ShortArray, count: Int) {
        var remaining = count
        var srcPos = 0
        while (remaining > 0) {
            val dst = (written % capacity).toInt()
            val n = minOf(remaining, capacity - dst)
            System.arraycopy(src, srcPos, buf, dst, n)
            written += n
            srcPos += n
            remaining -= n
        }
    }

    /** Samples [start, start+count), or null if some of them were never written or are already overwritten. */
    @Synchronized
    fun read(start: Long, count: Int): ShortArray? {
        if (start < 0 || count < 0 || start + count > written || start < written - capacity) return null
        val out = ShortArray(count)
        var pos = start
        var outPos = 0
        while (outPos < count) {
            val from = (pos % capacity).toInt()
            val n = minOf(count - outPos, capacity - from)
            System.arraycopy(buf, from, out, outPos, n)
            pos += n
            outPos += n
        }
        return out
    }
}
