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
    @Test fun profileIsolationAndSerialization() {
        val old=Dashboard.starter()
        val lib=ProfileLibrary.fromLegacy(old)
        val next=lib.add("Loading",Preset.LOADING.create())
        val counted=next.update(next.active.dashboard.apply(next.active.dashboard.bubbles.first{it.label=="Load"}.actions))
        assertEquals(listOf(1L,9L),counted.active.dashboard.counters.map{it.value})
        assertEquals(old,counted.select(lib.activeId).active.dashboard)
        assertEquals(counted,Json.decodeFromString<ProfileLibrary>(Json.encodeToString(counted)))
        assertEquals(lib.activeId,counted.remove(counted.activeId).activeId)
        assertEquals(lib,lib.remove(lib.activeId))
    }
    @Test fun presetsAndLegacyMigration() {
        Preset.entries.forEach{p->assertEquals(1,p.create().bubbles.count{it.kind==Kind.MENU})}
        val d=Preset.LOADING.create()
        val n=(1..12).fold(d){a,_->a.apply(a.bubbles.first{it.label=="Load"}.actions)}
        assertEquals(listOf(10L,0L),n.counters.map{it.value})
        val legacy=Json.decodeFromString<Dashboard>(Json.encodeToString(d))
        assertEquals(legacy,ProfileLibrary.fromLegacy(legacy).active.dashboard)
    }
    @Test fun groupedHistoryAndRedo(){
        val d=Preset.LOADING.create()
        val n=d.apply(d.bubbles.first{it.label=="Load"}.actions,"Load")
        assertEquals(2,n.history.single().changes.size)
        assertEquals("Load",n.history.single().source)
        val undone=n.undoLast()
        assertEquals(d.counters,undone.counters)
        val redone=undone.redoLast()
        assertEquals(n.counters,redone.counters)
        assertEquals(listOf("Load","Undo","Redo"),redone.history.map{it.source})
        assertTrue(undone.apply(listOf(Action(d.counters.first().id))).redo.isEmpty())
        assertEquals(redone,Json.decodeFromString<Dashboard>(Json.encodeToString(redone)))
    }
    @Test fun bubbleAppearanceDefaultsAndPersistence(){
        val old=Dashboard.starter()
        val legacy=Json.encodeToString(old)
        assertTrue(Json.decodeFromString<Dashboard>(legacy).squish)
        val configured=old.copy(glass=false,squish=false)
        assertEquals(configured,Json.decodeFromString<Dashboard>(Json.encodeToString(configured)))
        assertEquals(old.bubbles,configured.bubbles)
    }
    @Test fun directResizePreservesCountAndAppearance(){
        val d=Dashboard.starter()
        val b=d.bubbles.first()
        val n=d.resizeBubble(b.id,999,20,.25f,.4f)
        val resized=n.bubbles.first()
        assertEquals(400,resized.width)
        assertEquals(48,resized.height)
        assertEquals(.25f,resized.x,.001f)
        assertEquals(.4f,resized.y,.001f)
        assertEquals(d.counters,n.counters)
        assertEquals(b.actions,resized.actions)
        assertEquals(d,d.resizeBubble(d.bubbles.last().id,100,100,0f,0f))
        val colored=resized.copy(textColor=0xFF123456,borderWidth=0f)
        assertEquals(colored,Json.decodeFromString<Bubble>(Json.encodeToString(colored)))
    }
    @Test fun pinchRotationPersistsWithoutChangingCounts(){
        val d=Dashboard.starter();val b=d.bubbles.first()
        val pose=BubblePose.from(b,360f,600f)
        val zoom=pose.gesture(pose.cx,pose.cy,0f,0f,1.2f,30f,360f,600f)
        assertTrue(zoom.width>pose.width)
        assertEquals(30f,zoom.angle,.001f)
        assertTrue(zoom.contains(zoom.cx,zoom.cy,b.circle))
        val n=d.transformBubble(b.id,zoom.width.toInt(),zoom.height.toInt(),zoom.x(360f),zoom.y(600f),zoom.angle)
        assertEquals(d.counters,n.counters)
        assertEquals(30f,n.bubbles.first().rotation,.001f)
        assertEquals(-90f,normalizeAngle(270f),.001f)
        assertEquals(n,Json.decodeFromString<Dashboard>(Json.encodeToString(n)))
    }
    @Test fun magneticAlignmentIsLocalAndOptional(){
        val moving=BubblePose("a",60f,60f,94f,144f,0f)
        val other=BubblePose("b",60f,60f,100f,260f,0f)
        val near=moving.magnetize(listOf(other),360f,600f,8f,false)
        assertEquals(100f,near.pose.cx,.001f)
        assertNotNull(near.guideX)
        assertEquals(144f,near.pose.cy,.001f)
        val far=moving.copy(cx=80f).magnetize(listOf(other),360f,600f,8f,false)
        assertEquals(80f,far.pose.cx,.001f)
        assertNull(far.guideX)
        val tilted=moving.copy(angle=28f)
        assertEquals(30f,tilted.magnetize(emptyList(),360f,600f,8f,true).pose.angle,.001f)
        assertEquals(28f,tilted.magnetize(emptyList(),360f,600f,8f,false).pose.angle,.001f)
        val d=Dashboard.starter().copy(magnets=false,magnetStrength=12,snapAngle=false)
        assertEquals(d,Json.decodeFromString<Dashboard>(Json.encodeToString(d)))
    }
    @Test fun successiveDragsStartAtLastCommittedPosition(){
        val initial=Dashboard.starter()
        val b=initial.bubbles.first()
        val cw=360f;val ch=600f
        val start=BubblePose.from(b,cw,ch)
        val first=start.gesture(start.cx,start.cy,12f,24f,1f,0f,cw,ch)
        val saved=initial.transformBubble(b.id,first.width.toInt(),first.height.toInt(),first.x(cw),first.y(ch),first.angle)
        val resumed=BubblePose.from(saved.bubbles.first(),cw,ch)
        assertEquals(first.cx,resumed.cx,.001f)
        assertEquals(first.cy,resumed.cy,.001f)
        val second=resumed.gesture(resumed.cx,resumed.cy,-7f,30f,1f,0f,cw,ch)
        assertEquals(resumed.cx-7f,second.cx,.001f)
        assertEquals(resumed.cy+30f,second.cy,.001f)
        val final=saved.transformBubble(b.id,second.width.toInt(),second.height.toInt(),second.x(cw),second.y(ch),second.angle)
        assertEquals(initial.counters,final.counters)
        assertEquals(second.cx,BubblePose.from(final.bubbles.first(),cw,ch).cx,.001f)
    }
    @Test fun physicalKeysFollowBubbleActionsAndLegacyVolume(){
        val d=Dashboard.starter()
        val button=d.bubbles.first{it.kind==Kind.BUTTON}
        val other=d.bubbles.last{it.kind==Kind.BUTTON}
        val legacy=d.copy(volumeUp=other.actions)
        assertEquals(other.actions,legacy.actionsForKey(24))
        val bound=legacy.assignKey(24,button.id).assignKey(29,button.id).assignKey(87,other.id)
        assertEquals(button.actions,bound.actionsForKey(24))
        assertEquals(button.actions,bound.actionsForKey(29))
        assertEquals(other.actions,bound.actionsForKey(87))
        val changed=bound.copy(bubbles=bound.bubbles.map{if(it.id==button.id)it.copy(actions=other.actions)else it})
        assertEquals(other.actions,changed.actionsForKey(29))
        assertEquals(other.actions,bound.unassignKey(24).actionsForKey(24))
        assertTrue(bound.removeBubble(button.id).actionsForKey(29).isEmpty())
        assertFalse(PhysicalKeys.allowed(3));assertFalse(PhysicalKeys.allowed(4));assertFalse(PhysicalKeys.allowed(26))
        assertEquals(bound,Json.decodeFromString<Dashboard>(Json.encodeToString(bound)))
    }
    @Test fun shortcutsAndHiddenBubblesRemainFunctional(){
        val d=Dashboard.starter()
        val b=d.bubbles.first{it.kind==Kind.BUTTON}
        val display=d.bubbles.first{it.kind==Kind.COUNTER}
        val a=Shortcuts.parse("A")!!
        val shifted=Shortcuts.parse("Shift-A")!!
        val ctrl=Shortcuts.parse("Ctrl-Shift-B")!!
        assertNotEquals(a,shifted)
        assertEquals(ctrl,Shortcuts.parse(Shortcuts.label(ctrl)))
        assertEquals(listOf(a,shifted,87),Shortcuts.parseList("A, Shift-A, next track, A").values)
        assertEquals("A, Shift-A",Shortcuts.append("A",shifted))
        assertTrue(Shortcuts.parseList("A, nonsense").errors.isNotEmpty())
        val hidden=d.setBubbleKeys(b.id,listOf(a,shifted,87)).copy(bubbles=d.bubbles.map{
            if(it.id==b.id||it.id==display.id)it.copy(hidden=true)else it})
        assertFalse(hidden.visibleBubbles().any{it.id==b.id||it.id==display.id})
        assertTrue(hidden.copy(showHidden=true).visibleBubbles().any{it.id==b.id})
        assertEquals(b.actions,hidden.actionsForKey(shifted))
        val counted=hidden.apply(hidden.actionsForKey(a))
        assertEquals(1L,counted.counters.first().value)
        assertEquals(hidden,Json.decodeFromString<Dashboard>(Json.encodeToString(hidden)))
        assertTrue(hidden.removeBubble(b.id).actionsForKey(shifted).isEmpty())
    }

    @Test fun randomGeneratorRangeAndHistory(){
        val d=Preset.RANDOM.create()
        val c=d.counters.single()
        val roll=d.bubbles.first{it.kind==Kind.BUTTON}
        val action=roll.actions.single()
        assertEquals(Operation.RANDOM,action.operation)
        val rng=kotlin.random.Random(42)
        var next=d
        repeat(1000){
            next=next.apply(listOf(action),"Roll",rng)
            assertTrue(next.counters.single().value in 1L..100L)
        }
        val same=next.apply(listOf(Action(c.id,Operation.RANDOM,randomMin=7,randomMax=7)),"Roll",rng)
        val again=same.apply(listOf(Action(c.id,Operation.RANDOM,randomMin=7,randomMax=7)),"Roll",rng)
        assertEquals(7L,again.counters.single().value)
        assertEquals(7L,again.history.last().rolls.single().result)
        assertEquals(same.undo,again.undo)
        assertEquals(again,Json.decodeFromString<Dashboard>(Json.encodeToString(again)))
        val mapped=again.assignKey(29,roll.id)
        assertEquals(Operation.RANDOM,mapped.actionsForKey(29).single().operation)
    }
    @Test fun randomInclusiveExtremesAndBounds(){
        val rng=kotlin.random.Random(99)
        repeat(100){
            assertTrue(randomInclusive(Long.MAX_VALUE-1,Long.MAX_VALUE,rng)>=Long.MAX_VALUE-1)
            assertTrue(randomInclusive(Long.MIN_VALUE,Long.MIN_VALUE+1,rng)<=Long.MIN_VALUE+1)
            randomInclusive(Long.MIN_VALUE,Long.MAX_VALUE,rng)
        }
        val c=Counter(name="Limited",minimum=-2,maximum=2)
        val d=Dashboard(counters=listOf(c),bubbles=listOf(Bubble(kind=Kind.MENU)))
        val a=Action(c.id,Operation.RANDOM,randomMin=-100,randomMax=100)
        repeat(100){
            val n=d.apply(listOf(a),"Roll",rng)
            assertTrue(n.counters.single().value in -2L..2L)
            assertEquals(-2L,n.history.last().rolls.single().minimum)
        }
        assertEquals(d,d.apply(listOf(Action(c.id,Operation.RANDOM,randomMin=10,randomMax=20)),"Roll",rng))
        val first=d.apply(listOf(Action(c.id,Operation.RANDOM,randomMin=2,randomMax=2)),"Roll",rng)
        assertEquals(0L,first.undoLast().counters.single().value)
        assertEquals(2L,first.undoLast().redoLast().counters.single().value)
    }

    @Test fun linkedRollsSolveFeasibleRangesEvenWithForwardReferences(){
        val a=Counter(name="A");val b=Counter(name="B")
        val d=Dashboard(counters=listOf(a,b),bubbles=listOf(Bubble(kind=Kind.MENU)))
        val rng=kotlin.random.Random(456)
        val first=Action(a.id,Operation.RANDOM,randomMin=1,randomMax=100,relation=RandomRelation.LESS,referenceId=b.id)
        val second=Action(b.id,Operation.RANDOM,randomMin=1,randomMax=2)
        repeat(100){
            val n=d.applyChecked(listOf(first,second),"Roll",rng)
            assertEquals(listOf(1L,2L),n.counters.map{it.value})
            assertEquals(2,n.history.last().rolls.size)
        }
        val impossible=second.copy(randomMax=1)
        assertNotNull(randomRulesError(d.counters,listOf(first,impossible)))
        assertEquals(d,d.apply(listOf(first,impossible),"Roll",rng))
        try{d.applyChecked(listOf(Action(a.id,amount=7),first,impossible),"Roll",rng);fail("Expected impossible rule")}catch(_:RandomRuleException){}
    }
    @Test fun linkedRollModesAndLongBoundaries(){
        val a=Counter(name="A");val b=Counter(name="B")
        val d=Dashboard(counters=listOf(a,b),bubbles=listOf(Bubble(kind=Kind.MENU)))
        val rng=kotlin.random.Random(31)
        for(mode in RandomRelation.entries.filter{it!=RandomRelation.INDEPENDENT}){
            repeat(50){
                val n=d.applyChecked(listOf(
                    Action(a.id,Operation.RANDOM,randomMin=-100,randomMax=100),
                    Action(b.id,Operation.RANDOM,randomMin=-100,randomMax=100,relation=mode,referenceId=a.id,distance=5)
                ),"Roll",rng)
                val x=n.counters[0].value;val y=n.counters[1].value
                assertTrue(when(mode){
                    RandomRelation.LESS->y<x
                    RandomRelation.GREATER->y>x
                    RandomRelation.AT_MOST->y<=x
                    RandomRelation.AT_LEAST->y>=x
                    RandomRelation.SAME->y==x
                    RandomRelation.WITHIN->kotlin.math.abs(y-x)<=5
                    RandomRelation.EXACT_ABOVE->y-x==5L
                    RandomRelation.EXACT_BELOW->x-y==5L
                    RandomRelation.MIN_ABOVE->y-x>=5
                    RandomRelation.MIN_BELOW->x-y>=5
                    else->true
                })
            }
        }
        val extreme=listOf(Action(a.id,Operation.RANDOM,randomMin=Long.MIN_VALUE,randomMax=Long.MAX_VALUE),
            Action(b.id,Operation.RANDOM,randomMin=Long.MAX_VALUE,randomMax=Long.MAX_VALUE,relation=RandomRelation.EXACT_ABOVE,referenceId=a.id,distance=1))
        val n=d.applyChecked(extreme,"Roll",rng)
        assertEquals(Long.MAX_VALUE-1,n.counters[0].value)
        assertEquals(Long.MAX_VALUE,n.counters[1].value)
        assertEquals(extreme,Json.decodeFromString<List<Action>>(Json.encodeToString(extreme)))
    }
}
