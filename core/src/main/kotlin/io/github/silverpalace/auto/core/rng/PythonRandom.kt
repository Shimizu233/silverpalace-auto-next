package io.github.silverpalace.auto.core.rng

import java.math.BigInteger
import java.security.MessageDigest

/**
 * Exact CPython 3.x Mersenne Twister (`random.Random`) port supporting string seeds (version=2),
 * `getrandbits`, `_randbelow_with_getrandbits`, and `sample`.
 */
@OptIn(ExperimentalUnsignedTypes::class)
class PythonRandom(seed: String) {
    private val mt = UIntArray(N)
    private var mti: Int = N + 1

    init {
        seedString(seed)
    }

    private fun seedString(seed: String) {
        val raw = seed.toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-512").digest(raw)
        val combined = ByteArray(raw.size + digest.size)
        raw.copyInto(combined, 0)
        digest.copyInto(combined, raw.size)
        val bigInt = BigInteger(1, combined)
        val mask = BigInteger.valueOf(0xFFFFFFFFL)
        val keyList = ArrayList<UInt>()
        var rem = bigInt
        while (rem > BigInteger.ZERO) {
            keyList.add(rem.and(mask).toInt().toUInt())
            rem = rem.shiftRight(32)
        }
        val key = if (keyList.isEmpty()) uintArrayOf(0u) else keyList.toUIntArray()
        initByArray(key)
    }

    private fun initGenRand(s: UInt) {
        mt[0] = s
        var idx = 1
        while (idx < N) {
            val prev = mt[idx - 1]
            mt[idx] = 1812433253u * (prev xor (prev shr 30)) + idx.toUInt()
            idx++
        }
        mti = N
    }

    private fun initByArray(initKey: UIntArray) {
        initGenRand(19650218u)
        var i = 1
        var j = 0
        var k = maxOf(N, initKey.size)
        while (k > 0) {
            val prev = mt[i - 1]
            mt[i] = (mt[i] xor ((prev xor (prev shr 30)) * 1664525u)) + initKey[j] + j.toUInt()
            i++
            j++
            if (i >= N) {
                mt[0] = mt[N - 1]
                i = 1
            }
            if (j >= initKey.size) j = 0
            k--
        }
        k = N - 1
        while (k > 0) {
            val prev = mt[i - 1]
            mt[i] = (mt[i] xor ((prev xor (prev shr 30)) * 1566083941u)) - i.toUInt()
            i++
            if (i >= N) {
                mt[0] = mt[N - 1]
                i = 1
            }
            k--
        }
        mt[0] = 0x80000000u
    }

    fun nextUInt32(): UInt {
        if (mti >= N) {
            var kk = 0
            while (kk < N - M) {
                val y = (mt[kk] and UPPER_MASK) or (mt[kk + 1] and LOWER_MASK)
                mt[kk] = mt[kk + M] xor (y shr 1) xor MAG01[(y and 1u).toInt()]
                kk++
            }
            while (kk < N - 1) {
                val y = (mt[kk] and UPPER_MASK) or (mt[kk + 1] and LOWER_MASK)
                mt[kk] = mt[kk + (M - N)] xor (y shr 1) xor MAG01[(y and 1u).toInt()]
                kk++
            }
            val y = (mt[N - 1] and UPPER_MASK) or (mt[0] and LOWER_MASK)
            mt[N - 1] = mt[M - 1] xor (y shr 1) xor MAG01[(y and 1u).toInt()]
            mti = 0
        }
        var y = mt[mti++]
        y = y xor (y shr 11)
        y = y xor ((y shl 7) and 0x9D2C5680u)
        y = y xor ((y shl 15) and 0xEFC60000u)
        y = y xor (y shr 18)
        return y
    }

    fun getRandBits(k: Int): Int {
        require(k in 0..32) { "k must be in 0..32, got $k" }
        if (k == 0) return 0
        return (nextUInt32() shr (32 - k)).toInt()
    }

    fun randBelow(n: Int): Int {
        require(n > 0) { "n must be positive, got $n" }
        val k = 32 - Integer.numberOfLeadingZeros(n)
        var r = getRandBits(k)
        while (r >= n) {
            r = getRandBits(k)
        }
        return r
    }

    /** Exact CPython 3.12 `Random.sample(population, k)`. */
    fun <T> sample(population: List<T>, k: Int): List<T> {
        val n = population.size
        require(k in 0..n) { "Sample larger than population or is negative: k=$k, n=$n" }
        val result = ArrayList<T>(k)
        var setSize = 21
        if (k > 5) {
            var pow4 = 4
            val target = k * 3
            while (pow4 < target) {
                pow4 = pow4 shl 2
            }
            setSize += pow4
        }
        if (n <= setSize) {
            val pool = ArrayList(population)
            for (i in 0 until k) {
                val j = randBelow(n - i)
                result.add(pool[j])
                pool[j] = pool[n - i - 1]
            }
        } else {
            val selected = HashSet<Int>(k * 2)
            for (i in 0 until k) {
                var j = randBelow(n)
                while (!selected.add(j)) {
                    j = randBelow(n)
                }
                result.add(population[j])
            }
        }
        return result
    }

    companion object {
        private const val N = 624
        private const val M = 397
        private const val MATRIX_A: UInt = 0x9908B0DFu
        private const val UPPER_MASK: UInt = 0x80000000u
        private const val LOWER_MASK: UInt = 0x7FFFFFFFu
        private val MAG01 = uintArrayOf(0u, MATRIX_A)
    }
}
