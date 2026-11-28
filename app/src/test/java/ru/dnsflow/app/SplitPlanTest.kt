package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.dnsflow.app.sync.Member
import ru.dnsflow.app.sync.SplitPlan

class SplitPlanTest {
    private val team = listOf(Member("a", "Аня"), Member("b", "Боря"), Member("c", "Вика"))

    @Test fun onePartPerPhoneByDefault() {
        val plan = SplitPlan.even(team)
        assertEquals(3, plan.parts)
        assertEquals(listOf(1, 2, 3), team.map { plan.partOf(it.id) })
    }

    @Test fun morePeopleThanPhonesLeavesPartsFree() {
        val plan = SplitPlan.even(team, parts = 4)
        assertEquals(listOf(1, 2, 3), team.map { plan.partOf(it.id) })
        assertTrue(team.none { plan.partOf(it.id) == 4 })
    }

    @Test fun fewerPartsKeepsValidChoicesAndRespreadsTheRest() {
        val plan = SplitPlan.even(team).assign("a", 2).withParts(2, team)
        assertEquals(2, plan.partOf("a")) // kept
        assertEquals(2, plan.partOf("b")) // kept
        assertEquals(1, plan.partOf("c")) // part 3 is gone: spread again (index 2 % 2 + 1)
    }

    @Test fun onePartMeansNoSplit() {
        val plan = SplitPlan.even(team, parts = 1)
        assertFalse(plan.isSplit)
        assertEquals(0, plan.partOf("a"))
        assertEquals(0, SplitPlan.even(team).partOf("stranger"))
    }

    @Test fun countIsClamped() {
        assertEquals(SplitPlan.MAX_PARTS, SplitPlan.even(team).withParts(SplitPlan.MAX_PARTS + 5, team).parts)
        assertEquals(1, SplitPlan.even(team).withParts(0, team).parts)
    }

    @Test fun rangesMatchRepoSplitAndCoverEveryPlace() {
        // Repo.split: place i (0-based) goes to part i * parts / total + 1.
        for (total in listOf(1, 7, 10, 41)) for (parts in 2..5) {
            val expected = (0 until total).groupBy { it * parts / total + 1 }
            for (k in 1..parts) {
                val positions = SplitPlan.range(k, parts, total).toList()
                assertEquals("total=$total parts=$parts k=$k", expected[k].orEmpty().map { it + 1 }, positions)
            }
        }
    }
}
