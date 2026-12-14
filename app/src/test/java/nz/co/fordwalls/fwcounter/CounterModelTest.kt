package nz.co.fordwalls.fwcounter
import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
class CounterModelTest {
    @Test fun independentAndAtomicUndo() {
        val d=Dashboard.starter().addCounter("Remaining")
        val a=d.counters[0].id;val b=d.counters[1].id
        val n=d.apply(listOf(Action(a,amount=3),Action(b,amount=-2)))
        assertEquals(listOf(3L,-2L),n.counters.map{it.value})
        assertEquals(d.counters,n.undoLast().counters)
    }
    @Test fun boundedOverflowAndReset() {
        val c=Counter(name="Bounded",start=5,value=5,minimum=-10,maximum=10)
        val d=Dashboard(counters=listOf(c),bubbles=listOf(Bubble(kind=Kind.MENU)))
        val n=d.apply(listOf(Action(c.id,amount=Long.MAX_VALUE)))
        assertEquals(10L,n.counters.single().value)
        assertEquals(5L,n.apply(listOf(Action(c.id,Operation.RESET))).counters.single().value)
    }
    @Test fun roundTripAndRecovery() {
        val d=Dashboard.starter()
        val n=d.move(d.bubbles.first().id,-2f,3f)
        assertEquals(0f,n.bubbles.first().x)
        assertEquals(1f,n.bubbles.first().y)
        assertEquals(n,Json.decodeFromString<Dashboard>(Json.encodeToString(n)))
        assertEquals(1,n.bubbles.count{it.kind==Kind.MENU})
    }
    @Test fun deletionClearsAssignments() {
        val d=Dashboard.starter()
        val n=d.deleteCounter(d.counters.single().id)
        assertTrue(n.counters.isEmpty())
        assertTrue(n.bubbles.all{it.actions.isEmpty()})
    }
}
