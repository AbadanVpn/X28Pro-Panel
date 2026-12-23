package com.abadanvpn.x28manager

/**
 * Minimal pure-Kotlin QR Code encoder (no external dependency, the offline
 * Maven mirror has no ZXing). Byte mode with UTF-8, error correction level
 * M, versions 1..10 (enough for Wi-Fi payloads: up to ~213 bytes), mask
 * chosen by the standard penalty rules. Returns the module matrix where
 * true = dark module; no quiet zone included.
 */
internal object QrCode {

    private const val MIN_VERSION = 1
    private const val MAX_VERSION = 10

    // Index 0 unused; values for versions 1..10, ECC level M.
    private val ECC_CODEWORDS_PER_BLOCK =
        intArrayOf(-1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26)
    private val NUM_BLOCKS = intArrayOf(-1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5)

    /** Encodes [text]; throws IllegalArgumentException if it does not fit. */
    fun encode(text: String): Array<BooleanArray> {
        val data = text.toByteArray(Charsets.UTF_8)
        val version = versionForBytes(data.size)
        val codewords = buildCodewords(data, version)
        return drawMatrix(version, codewords)
    }

    fun versionFor(text: String): Int =
        versionForBytes(text.toByteArray(Charsets.UTF_8).size)

    private fun versionForBytes(size: Int): Int =
        (MIN_VERSION..MAX_VERSION).firstOrNull { v ->
            val countBits = if (v <= 9) 8 else 16
            4 + countBits + size * 8 <= numDataCodewords(v) * 8
        } ?: throw IllegalArgumentException(
            "Text too long for QR version $MAX_VERSION-M"
        )

    private fun numRawDataModules(version: Int): Int {
        var result = (16 * version + 128) * version + 64
        if (version >= 2) {
            val numAlign = version / 7 + 2
            result -= (25 * numAlign - 10) * numAlign - 55
            if (version >= 7) result -= 36
        }
        return result
    }

    private fun numDataCodewords(version: Int): Int =
        numRawDataModules(version) / 8 -
            ECC_CODEWORDS_PER_BLOCK[version] * NUM_BLOCKS[version]

    // ---- Data bit stream ----

    private class BitBuffer {
        val bits = mutableListOf<Boolean>()
        fun append(value: Int, length: Int) {
            for (i in length - 1 downTo 0) bits.add((value ushr i) and 1 != 0)
        }
    }

    private fun buildCodewords(data: ByteArray, version: Int): ByteArray {
        val capacityBits = numDataCodewords(version) * 8
        val bb = BitBuffer()
        bb.append(0x4, 4) // byte mode
        bb.append(data.size, if (version <= 9) 8 else 16)
        for (b in data) bb.append(b.toInt() and 0xFF, 8)
        // Terminator and byte alignment
        bb.append(0, minOf(4, capacityBits - bb.bits.size))
        bb.append(0, (8 - bb.bits.size % 8) % 8)
        // Pad bytes
        var pad = 0xEC
        while (bb.bits.size < capacityBits) {
            bb.append(pad, 8)
            pad = pad xor 0xEC xor 0x11
        }
        val dataCodewords = ByteArray(bb.bits.size / 8)
        for ((i, bit) in bb.bits.withIndex()) {
            if (bit) dataCodewords[i ushr 3] =
                (dataCodewords[i ushr 3].toInt() or (0x80 ushr (i and 7))).toByte()
        }
        // Split into blocks, compute ECC, interleave data then ECC
        val numBlocks = NUM_BLOCKS[version]
        val eccLen = ECC_CODEWORDS_PER_BLOCK[version]
        val totalCodewords = numRawDataModules(version) / 8
        val shortBlockLen = totalCodewords / numBlocks
        val longBlocks = totalCodewords % numBlocks
        val dataBlocks = mutableListOf<ByteArray>()
        val eccBlocks = mutableListOf<ByteArray>()
        val divisor = reedSolomonDivisor(eccLen)
        var k = 0
        for (i in 0 until numBlocks) {
            val datLen = shortBlockLen - eccLen +
                if (i >= numBlocks - longBlocks) 1 else 0
            val dat = dataCodewords.copyOfRange(k, k + datLen)
            k += datLen
            dataBlocks.add(dat)
            eccBlocks.add(reedSolomonRemainder(dat, divisor))
        }
        val result = ByteArray(totalCodewords)
        var idx = 0
        for (i in 0 until dataBlocks.maxOf { it.size }) {
            for (block in dataBlocks) {
                if (i < block.size) result[idx++] = block[i]
            }
        }
        for (i in 0 until eccLen) {
            for (block in eccBlocks) result[idx++] = block[i]
        }
        return result
    }

    // ---- Reed-Solomon over GF(256), primitive 0x11D ----

    private fun reedSolomonDivisor(degree: Int): ByteArray {
        val result = ByteArray(degree)
        result[degree - 1] = 1
        var root = 1
        for (i in 0 until degree) {
            for (j in result.indices) {
                result[j] = gfMultiply(result[j].toInt() and 0xFF, root).toByte()
                if (j + 1 < result.size) {
                    result[j] = (result[j].toInt() xor
                        (result[j + 1].toInt() and 0xFF)).toByte()
                }
            }
            root = gfMultiply(root, 0x02)
        }
        return result
    }

    private fun reedSolomonRemainder(data: ByteArray, divisor: ByteArray): ByteArray {
        val result = ByteArray(divisor.size)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor (result[0].toInt() and 0xFF)
            result.copyInto(result, 0, 1, result.size)
            result[result.size - 1] = 0
            for ((i, coef) in divisor.withIndex()) {
                result[i] = (result[i].toInt() xor
                    gfMultiply(coef.toInt() and 0xFF, factor)).toByte()
            }
        }
        return result
    }

    private fun gfMultiply(x: Int, y: Int): Int {
        var z = 0
        for (i in 7 downTo 0) {
            z = (z shl 1) xor if (z ushr 7 != 0) 0x11D else 0
            if ((y ushr i) and 1 != 0) z = z xor x
        }
        return z and 0xFF
    }

    // ---- Matrix drawing ----

    private fun drawMatrix(version: Int, data: ByteArray): Array<BooleanArray> {
        val size = version * 4 + 17
        var best: Array<BooleanArray>? = null
        var bestPenalty = Int.MAX_VALUE
        for (mask in 0..7) {
            val modules = Array(size) { BooleanArray(size) }
            val isFunction = Array(size) { BooleanArray(size) }
            drawFunctionPatterns(version, modules, isFunction)
            drawCodewords(data, modules, isFunction)
            applyMask(mask, modules, isFunction)
            drawFormatBits(mask, modules, isFunction)
            val penalty = penaltyScore(modules)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                best = modules
            }
        }
        return best!!
    }

    private fun setFunction(
        modules: Array<BooleanArray>, isFunction: Array<BooleanArray>,
        x: Int, y: Int, dark: Boolean
    ) {
        if (x in modules.indices && y in modules.indices) {
            modules[y][x] = dark
            isFunction[y][x] = true
        }
    }

    private fun drawFunctionPatterns(
        version: Int, modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>
    ) {
        val size = modules.size
        for (i in 0 until size) {
            setFunction(modules, isFunction, 6, i, i % 2 == 0)
            setFunction(modules, isFunction, i, 6, i % 2 == 0)
        }
        drawFinder(modules, isFunction, 3, 3)
        drawFinder(modules, isFunction, size - 4, 3)
        drawFinder(modules, isFunction, 3, size - 4)
        val align = alignmentPositions(version)
        for ((i, a) in align.withIndex()) {
            for ((j, b) in align.withIndex()) {
                if (!(i == 0 && j == 0 || i == 0 && j == align.size - 1 ||
                        i == align.size - 1 && j == 0)
                ) {
                    drawAlignment(modules, isFunction, a, b)
                }
            }
        }
        drawFormatBits(0, modules, isFunction)
        if (version >= 7) drawVersionBits(version, modules, isFunction)
    }

    private fun drawFinder(
        modules: Array<BooleanArray>, isFunction: Array<BooleanArray>,
        cx: Int, cy: Int
    ) {
        for (dy in -4..4) {
            for (dx in -4..4) {
                val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                setFunction(modules, isFunction, cx + dx, cy + dy, dist != 2 && dist != 4)
            }
        }
    }

    private fun drawAlignment(
        modules: Array<BooleanArray>, isFunction: Array<BooleanArray>,
        cx: Int, cy: Int
    ) {
        for (dy in -2..2) {
            for (dx in -2..2) {
                setFunction(
                    modules, isFunction, cx + dx, cy + dy,
                    maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1
                )
            }
        }
    }

    private fun alignmentPositions(version: Int): IntArray {
        if (version == 1) return intArrayOf()
        val num = version / 7 + 2
        val step = if (version == 32) 26 else
            (version * 4 + num * 2 + 1) / (num * 2 - 2) * 2
        val result = IntArray(num)
        result[0] = 6
        var pos = version * 4 + 10
        for (i in num - 1 downTo 1) {
            result[i] = pos
            pos -= step
        }
        return result
    }

    private fun drawFormatBits(
        mask: Int, modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>
    ) {
        val size = modules.size
        // ECC level M indicator bits = 00
        val data = (0b00 shl 3) or mask
        var rem = data
        repeat(10) { rem = (rem shl 1) xor if (rem ushr 9 != 0) 0x537 else 0 }
        val bits = ((data shl 10) or rem) xor 0x5412
        fun bit(i: Int) = (bits ushr i) and 1 != 0
        for (i in 0..5) setFunction(modules, isFunction, 8, i, bit(i))
        setFunction(modules, isFunction, 8, 7, bit(6))
        setFunction(modules, isFunction, 8, 8, bit(7))
        setFunction(modules, isFunction, 7, 8, bit(8))
        for (i in 9..14) setFunction(modules, isFunction, 14 - i, 8, bit(i))
        for (i in 0..7) setFunction(modules, isFunction, size - 1 - i, 8, bit(i))
        for (i in 8..14) setFunction(modules, isFunction, 8, size - 15 + i, bit(i))
        setFunction(modules, isFunction, 8, size - 8, true) // dark module
    }

    private fun drawVersionBits(
        version: Int, modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>
    ) {
        val size = modules.size
        var rem = version
        repeat(12) { rem = (rem shl 1) xor if (rem ushr 11 != 0) 0x1F25 else 0 }
        val bits = (version shl 12) or rem
        for (i in 0..17) {
            val dark = (bits ushr i) and 1 != 0
            setFunction(modules, isFunction, size - 11 + i % 3, i / 3, dark)
            setFunction(modules, isFunction, i / 3, size - 11 + i % 3, dark)
        }
    }

    private fun drawCodewords(
        data: ByteArray, modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>
    ) {
        val size = modules.size
        var i = 0
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (vert in 0 until size) {
                for (j in 0..1) {
                    val x = right - j
                    val upward = (right + 1) and 2 == 0
                    val y = if (upward) size - 1 - vert else vert
                    if (!isFunction[y][x] && i < data.size * 8) {
                        modules[y][x] =
                            (data[i ushr 3].toInt() ushr (7 - (i and 7))) and 1 != 0
                        i++
                    }
                }
            }
            right -= 2
        }
    }

    private fun applyMask(
        mask: Int, modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>
    ) {
        val size = modules.size
        for (y in 0 until size) {
            for (x in 0 until size) {
                val invert = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> (x / 3 + y / 2) % 2 == 0
                    5 -> x * y % 2 + x * y % 3 == 0
                    6 -> (x * y % 2 + x * y % 3) % 2 == 0
                    7 -> ((x + y) % 2 + x * y % 3) % 2 == 0
                    else -> false
                }
                if (invert && !isFunction[y][x]) modules[y][x] = !modules[y][x]
            }
        }
    }

    // ---- Penalty scoring (standard four rules) ----

    private fun penaltyScore(modules: Array<BooleanArray>): Int {
        val size = modules.size
        var result = 0
        for (y in 0 until size) {
            var runColor = false
            var runLen = 0
            for (x in 0 until size) {
                if (modules[y][x] == runColor) {
                    runLen++
                    if (runLen == 5) result += 3 else if (runLen > 5) result++
                } else {
                    runColor = modules[y][x]
                    runLen = 1
                }
            }
        }
        for (x in 0 until size) {
            var runColor = false
            var runLen = 0
            for (y in 0 until size) {
                if (modules[y][x] == runColor) {
                    runLen++
                    if (runLen == 5) result += 3 else if (runLen > 5) result++
                } else {
                    runColor = modules[y][x]
                    runLen = 1
                }
            }
        }
        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val c = modules[y][x]
                if (c == modules[y][x + 1] && c == modules[y + 1][x] &&
                    c == modules[y + 1][x + 1]
                ) result += 3
            }
        }
        for (y in 0 until size) {
            var bits = 0
            for (x in 0 until size) {
                bits = ((bits shl 1) and 0x7FF) or if (modules[y][x]) 1 else 0
                if (x >= 10 && (bits == 0x5D0 || bits == 0x05D)) result += 40
            }
        }
        for (x in 0 until size) {
            var bits = 0
            for (y in 0 until size) {
                bits = ((bits shl 1) and 0x7FF) or if (modules[y][x]) 1 else 0
                if (y >= 10 && (bits == 0x5D0 || bits == 0x05D)) result += 40
            }
        }
        val dark = modules.sumOf { row -> row.count { it } }
        val total = size * size
        val k = (kotlin.math.abs(dark * 20L - total * 10L) + total - 1) / total - 1
        result += k.toInt() * 10
        return result
    }
}
