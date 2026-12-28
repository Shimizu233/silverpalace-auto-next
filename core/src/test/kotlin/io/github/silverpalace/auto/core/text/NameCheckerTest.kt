package io.github.silverpalace.auto.core.text

import io.github.silverpalace.auto.core.engine.ValueShop
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NameCheckerTest {
    private val checker = NameChecker()
    private val refs = checker.refs
    private val modeled = ValueShop.MODELED
    private val lagers = setOf(
        "孤独拉格", "完美拉格", "四彩拉格", "琥珀拉格", "双料拉格", "同心拉格", "五月拉格", "三花拉格", "烟熏拉格",
    )
    private val known = modeled + lagers

    @Test
    fun loadsBundledReferenceDescriptions() {
        assertEquals(80, refs.size)
        assertTrue("双射之冠" in refs)
        assertTrue("双子之冠" in refs)
    }

    @Test
    fun shopNameExactAndAliasAndCorrections() {
        assertEquals("双子之冠", checker.shopName("双子之冠", refs.getValue("双子之冠"), known).name)
        assertEquals("孪生之冠", checker.shopName("李生之冠", refs.getValue("孪生之冠"), known).name)
        assertEquals("双射之冠", checker.shopName("双子之冠", refs.getValue("双射之冠"), known).name)
        assertEquals("默契之冠", checker.shopName("墨契之冠", refs.getValue("默契之冠"), known).name)
        assertEquals(
            "流淌之冠",
            checker.shopName("流淌之冠", refs.getValue("流淌之冠") + "狡猾:可信度+10", known).name,
        )
        assertEquals(
            "偶合之冠",
            checker.shopName("偶合之冠", "偶数传闻（10、8、6、4、2）计分时+4可信度", known).name,
        )
        assertNull(checker.shopName("", refs.getValue("双子之冠"), known).name)
    }

    @Test
    fun shopMissingReferenceIsNotReplaced() {
        val reduced = NameChecker(refs - "流淌之冠")
        for (title in listOf("流淌之冠", "众者之冠", "流淌之冖")) {
            assertNotEquals(
                "众者之冠",
                reduced.shopName(title, "打出的传闻包含连环类型+12可信度", known).name,
            )
        }
    }

    @Test
    fun shopEveryModeledCardSwappedToSimilarName() {
        assertTrue(setOf("好事之徒").containsAll(modeled - refs.keys))
        for (real in modeled.intersect(refs.keys)) {
            for (other in NameChecker.similar(real, modeled)) {
                if (other != real) {
                    val got = checker.shopName(other, refs.getValue(real), known).name
                    assertTrue(got == real || got == null, "$real read as $other -> $got")
                }
            }
        }
    }

    @Test
    fun noReferenceBlocksSaleEvenForExactTitle() {
        val reduced = NameChecker(refs - "双子之冠")
        val held = listOf("双射之冠", "双子之冠", "饱和集")
        for (desc in listOf("", refs.getValue("双射之冠"))) {
            assertNull(reduced.heldName("双子之冠", desc, held).name)
        }
        assertNull(checker.heldName("好事之徒", "恐惧", listOf("好事之徒")).name)
    }

    @Test
    fun heldNameRules() {
        val held = listOf("双射之冠", "双子之冠", "饱和集")
        assertEquals("双射之冠", checker.heldName("双射之冠", refs.getValue("双射之冠"), held).name)
        assertNull(checker.heldName("双子之冠", refs.getValue("双射之冠"), held).name)
        assertNull(checker.heldName("", "打出的传闻包含成对类型+8可信度", held).name)
        assertNull(checker.heldName("苦俢", refs.getValue("苦修"), listOf("苦修", "特权")).name)
        assertEquals("孪生之冠", checker.heldName("李生之冠", refs.getValue("孪生之冠"), listOf("孪生之冠", "饱和集")).name)
        assertEquals("霜雪之冠", checker.heldName("霜雪之寇", refs.getValue("霜雪之冠"), listOf("霜雪之冠", "血蔷之冠")).name)
    }

    @Test
    fun heldNameNeverConfusesAnyOtherHeldCard() {
        assertTrue(setOf("好事之徒").containsAll(modeled - refs.keys))
        val allHeld = modeled.sorted()
        for (real in modeled.intersect(refs.keys)) {
            for (other in allHeld) {
                if (other != real) {
                    assertNotEquals(
                        other,
                        checker.heldName(other, refs.getValue(real), allHeld).name,
                        "$real shown as $other",
                    )
                }
            }
        }
    }
}
