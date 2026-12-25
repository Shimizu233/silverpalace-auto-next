package io.github.silverpalace.auto.core.rng

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PythonRandomTest {
    @Test
    fun matchesCpythonGoldenVectors() {
        val cases = listOf(
            Triple(
                "value-policy-probes-v1",
                listOf(1773953606u, 2759278959u, 16251393u, 1337507595u),
                listOf(31, 28, 37, 8, 49),
            ),
            Triple(
                "AMKRKFTS7R6M3R3S3",
                listOf(3879029786u, 1049206584u, 2171734230u, 876882953u),
                listOf(2, 13, 38, 46, 7),
            ),
            Triple(
                "KF|QR|QS|JF|TR|TF|7R|3R/3000/2/3/leftover",
                listOf(1260227027u, 2932131834u, 769417136u, 1512599396u),
                listOf(30, 11, 43, 10, 28),
            ),
        )

        val deck = (0 until 52).toList()
        for ((seed, expectedBits, expectedSample) in cases) {
            val r1 = PythonRandom(seed)
            val bits = List(4) { r1.nextUInt32() }
            assertEquals(expectedBits, bits, "bits32 mismatch for seed '$seed'")
            assertEquals(expectedSample, r1.sample(deck, 5), "sample(52, 5) mismatch for seed '$seed'")
        }
    }
}
