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
    @Test fun stepActionsAndOrderedTargets() {
        val d=Dashboard.starter().addCounter("Other")
        val a=d.counters[0].id; val b=d.counters[1].id
        val configured=d.copy(counters=d.counters.map{if(it.id==a)it.copy(step=7)else it})
        val n=configured.apply(listOf(Action(a,useStep=true),Action(b,Operation.SET,20),Action(a,amount=-1,useStep=true),Action(b,amount=-3)))
        assertEquals(listOf(0L,17L),n.counters.map{it.value})
        assertEquals(configured.counters,n.undoLast().counters)
    }
    @Test fun duplicateAndLayerDoNotDeleteCounter() {
        val d=Dashboard.starter(); val b=d.bubbles.first()
        val n=d.duplicateBubble(b.id)
        assertEquals(d.counters,n.counters)
        assertEquals(d.bubbles.size+1,n.bubbles.size)
        assertEquals(b.counterId,n.bubbles.last().counterId)
        assertEquals(b.id,n.layer(b.id,true).bubbles.last().id)
        assertEquals(d.counters,d.removeBubble(b.id).counters)
        val menu=d.bubbles.last()
        assertEquals(d,d.removeBubble(menu.id))
    }
    @Test fun snappingAndLegacyFields() {
        val d=Dashboard.starter().copy(snap=true,theme="Mustang")
        val n=d.move(d.bubbles.first().id,.123f,.879f)
        assertEquals(.1f,n.bubbles.first().x,.001f)
        assertEquals(.9f,n.bubbles.first().y,.001f)
        assertEquals(n,Json.decodeFromString<Dashboard>(Json.encodeToString(n)))
        assertFalse(Json.decodeFromString<Action>("""{"counterId":"x","amount":3}""").useStep)
    }
}
