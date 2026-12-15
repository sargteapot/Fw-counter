package nz.co.fordwalls.fwcounter

import kotlinx.serialization.Serializable
import java.util.UUID
import kotlin.random.Random

fun newId() = UUID.randomUUID().toString()
@Serializable data class Counter(
    val id: String = newId(), val name: String = "Counter", val value: Long = 0,
    val start: Long = 0, val step: Long = 1, val minimum: Long? = null, val maximum: Long? = null
) {
    init { require(name.isNotBlank() && step > 0 && (minimum == null || maximum == null || minimum <= maximum))
        require(clamp(start) == start && clamp(value) == value) }
    fun clamp(n: Long): Long = n.coerceAtLeast(minimum ?: Long.MIN_VALUE).coerceAtMost(maximum ?: Long.MAX_VALUE)
}
@Serializable enum class Kind { COUNTER, BUTTON, MENU }
@Serializable enum class Operation { ADD, SET, RESET, RANDOM }
@Serializable data class Action(val counterId: String, val operation: Operation = Operation.ADD, val amount: Long = 1, val useStep: Boolean = false,
    val randomMin:Long=1, val randomMax:Long=100,
    val relation:RandomRelation=RandomRelation.INDEPENDENT,val referenceId:String?=null,val distance:Long=0) {
    init { require(operation!=Operation.RANDOM || (randomMin<=randomMax && distance>=0 && (relation==RandomRelation.INDEPENDENT || (referenceId!=null && referenceId!=counterId)))) }
}

/** Uniform inclusive sampling, including the entire signed Long range. */
internal fun randomInclusive(min:Long,max:Long,random:Random=Random.Default):Long {
    require(min<=max)
    return when {
        min==max -> min
        max<Long.MAX_VALUE -> random.nextLong(min,max+1)
        min>Long.MIN_VALUE -> random.nextLong(min-1,max)+1
        else -> random.nextLong()
    }
}
@Serializable data class Bubble(
    val id: String = newId(), val kind: Kind, val counterId: String? = null,
    val label: String = "", val actions: List<Action> = emptyList(),
    val x: Float = 0.5f, val y: Float = 0.5f, val width: Int = 104, val height: Int = 72,
    val color: Long = 0xFF175CA7, val opacity: Float = 1f, val textSize: Int = 26, val circle: Boolean = false,
    val textColor:Long = 0xFFFFFFFF, val borderWidth:Float = 1.2f, val rotation:Float = 0f, val hidden:Boolean = false
) {
    init { require(x in 0f..1f && y in 0f..1f && width in 48..400 && height in 48..400 &&
        opacity in 0.2f..1f && textSize in 12..72 && textColor in 0xFF000000L..0xFFFFFFFFL && borderWidth in 0f..4f && rotation in -180f..180f) }
}
@Serializable data class CountChange(val name:String,val before:Long,val after:Long)
@Serializable data class RandomRoll(val name:String,val minimum:Long,val maximum:Long,val result:Long)
@Serializable data class CountEvent(val at:Long,val source:String,val changes:List<CountChange>,val rolls:List<RandomRoll> = emptyList())
@Serializable data class Dashboard(
    val schema: Int = 1, val counters: List<Counter>, val bubbles: List<Bubble>,
    val undo: List<Map<String, Long>> = emptyList(), val haptics: Boolean = true,
    val physical: Boolean = false, val volumeUp: List<Action> = emptyList(), val volumeDown: List<Action> = emptyList(),
    val snap: Boolean = false, val theme: String = "Falcon",
    val sound: Boolean = false, val soundStyle: String = "Click", val soundVolume: Int = 45,
    val redo:List<Map<String,Long>> = emptyList(), val history:List<CountEvent> = emptyList(), val glass:Boolean = true, val squish:Boolean = true,
    val magnets:Boolean = false, val snapAngle:Boolean = true, val magnetStrength:Int = 8,
    val keyAssignments:Map<Int,String> = emptyMap(), val showHidden:Boolean = false
) {
    init {
        require(magnetStrength in 3..20 && soundStyle in listOf("Click","Beep","Chime") && soundVolume in 0..100 && theme in listOf("Falcon", "Mustang", "Midnight") && schema == 1 && counters.map { it.id }.distinct().size == counters.size &&
            bubbles.map { it.id }.distinct().size == bubbles.size && bubbles.count { it.kind == Kind.MENU } == 1)
        require(keyAssignments.size<=128 && keyAssignments.all{(key,id)->Shortcuts.valid(key) && bubbles.any{it.id==id && it.kind==Kind.BUTTON}})
        val ids = counters.map { it.id }.toSet()
        require(bubbles.all { b -> (b.kind != Kind.COUNTER || b.counterId in ids) && b.actions.all { it.counterId in ids && (it.operation!=Operation.RANDOM || it.relation==RandomRelation.INDEPENDENT || it.referenceId in ids) } })
        require((volumeUp + volumeDown).all { it.counterId in ids && (it.operation!=Operation.RANDOM || it.relation==RandomRelation.INDEPENDENT || it.referenceId in ids) })
    }
    fun apply(actions:List<Action>,source:String="Count",random:Random=Random.Default):Dashboard =
        try{applyChecked(actions,source,random)}catch(_:RandomRuleException){this}

    fun applyChecked(actions:List<Action>,source:String="Count",random:Random=Random.Default):Dashboard {
        var next=counters
        val rolls=mutableListOf<RandomRoll>()
        var i=0
        while(i<actions.size){
            val a=actions[i]
            if(a.operation==Operation.RANDOM){
                val start=i
                while(i<actions.size && actions[i].operation==Operation.RANDOM)i++
                val group=actions.subList(start,i)
                if(group.any{it.relation!=RandomRelation.INDEPENDENT}){
                    val results=RandomPlan(next,group).sample(random)
                    group.zip(results).forEach{(action,roll)->
                        next=next.map{c->if(c.id==action.counterId)c.copy(value=roll.result)else c}
                        rolls.add(roll)
                    }
                }else group.forEach{action->
                    next=next.map{c->
                        if(c.id!=action.counterId)c else{
                            val low=maxOf(action.randomMin,c.minimum?:Long.MIN_VALUE)
                            val high=minOf(action.randomMax,c.maximum?:Long.MAX_VALUE)
                            if(low>high)c else{
                                val value=randomInclusive(low,high,random)
                                rolls.add(RandomRoll(c.name.take(80),low,high,value))
                                c.copy(value=value)
                            }
                        }
                    }
                }
                continue
            }
            next=next.map{c->
                if(c.id!=a.counterId)c else{
                    val delta=if(a.useStep)(if(a.amount<0)-c.step else c.step)else a.amount
                    val raw=when(a.operation){
                        Operation.RESET->c.start
                        Operation.SET->a.amount
                        Operation.ADD->try{Math.addExact(c.value,delta)}catch(_:ArithmeticException){if(delta>0)Long.MAX_VALUE else Long.MIN_VALUE}
                        Operation.RANDOM->c.value
                    }
                    c.copy(value=c.clamp(raw))
                }
            }
            i++
        }
        return recordValues(next,source,rolls)
    }
    private fun snapshot()=counters.associate{it.id to it.value}
    private fun events(next:List<Counter>,source:String,rolls:List<RandomRoll> = emptyList()):List<CountEvent>{
        val before=counters.associateBy{it.id}
        val changes=next.mapNotNull{c->before[c.id]?.let{old->if(old.value!=c.value)CountChange(c.name.take(80),old.value,c.value)else null}}
        return if(changes.isEmpty() && rolls.isEmpty())history else (history+CountEvent(System.currentTimeMillis(),source.take(80),changes,rolls)).takeLast(150)
    }
    fun recordValues(next:List<Counter>,source:String,rolls:List<RandomRoll> = emptyList()):Dashboard {
        if(next==counters && rolls.isEmpty())return this
        val changed=next.any{c->counters.find{it.id==c.id}?.value!=c.value}
        return copy(counters=next,undo=if(changed)(undo+listOf(snapshot())).takeLast(100)else undo,
            redo=if(changed)emptyList()else redo,history=events(next,source,rolls))
    }
    fun undoLast(): Dashboard {
        val old=undo.lastOrNull()?:return this
        val next=counters.map{c->c.copy(value=c.clamp(old[c.id]?:c.value))}
        return copy(counters=next,undo=undo.dropLast(1),redo=(redo+listOf(snapshot())).takeLast(100),history=events(next,"Undo"))
    }
    fun redoLast():Dashboard{
        val newer=redo.lastOrNull()?:return this
        val next=counters.map{c->c.copy(value=c.clamp(newer[c.id]?:c.value))}
        return copy(counters=next,redo=redo.dropLast(1),undo=(undo+listOf(snapshot())).takeLast(100),history=events(next,"Redo"))
    }
    private fun position(v: Float): Float {
        val clamped=v.coerceIn(0f,1f)
        return if(snap) kotlin.math.round(clamped*20f)/20f else clamped
    }
    fun move(id: String, x: Float, y: Float) = copy(bubbles = bubbles.map { if(it.id == id) it.copy(x=position(x), y=position(y)) else it })
    fun resizeBubble(id:String,width:Int,height:Int,x:Float,y:Float):Dashboard =
        copy(bubbles=bubbles.map{b->if(b.id==id && b.kind!=Kind.MENU)b.copy(
            width=width.coerceIn(48,400),height=height.coerceIn(48,400),
            x=x.coerceIn(0f,1f),y=y.coerceIn(0f,1f))else b})
    fun transformBubble(id:String,width:Int,height:Int,x:Float,y:Float,rotation:Float):Dashboard =
        copy(bubbles=bubbles.map{b->if(b.id==id && b.kind!=Kind.MENU)b.copy(
            width=width.coerceIn(48,400),height=height.coerceIn(48,400),
            x=x.coerceIn(0f,1f),y=y.coerceIn(0f,1f),
            rotation=normalizeAngle(rotation))else b})
    fun duplicateBubble(id:String):Dashboard {
        val b=bubbles.find{it.id==id && it.kind!=Kind.MENU} ?: return this
        return copy(bubbles=bubbles+b.copy(id=newId(),x=position(if(b.x>.9f)b.x-.1f else b.x+.08f),y=position(if(b.y>.9f)b.y-.1f else b.y+.08f)))
    }
    fun assignKey(code:Int,bubbleId:String):Dashboard {
        require(Shortcuts.valid(code) && bubbles.any{it.id==bubbleId && it.kind==Kind.BUTTON})
        return copy(keyAssignments=keyAssignments+(code to bubbleId))
    }
    fun unassignKey(code:Int)=copy(keyAssignments=keyAssignments-code)
    fun visibleBubbles()=bubbles.filter{it.kind!=Kind.MENU && (!it.hidden || showHidden)}
    fun setBubbleKeys(bubbleId:String,keys:Collection<Int>):Dashboard{
        require(bubbles.any{it.id==bubbleId && it.kind==Kind.BUTTON} && keys.all{Shortcuts.valid(it)})
        val next=keyAssignments.filterValues{it!=bubbleId}+keys.distinct().associateWith{bubbleId}
        require(next.size<=128)
        return copy(keyAssignments=next)
    }
    fun actionsForKey(code:Int):List<Action>{
        val assigned=keyAssignments[code]
        if(assigned!=null)return bubbles.firstOrNull{it.id==assigned && it.kind==Kind.BUTTON}?.actions.orEmpty()
        return when(code){24->volumeUp;25->volumeDown;else->emptyList()}
    }
    fun removeBubble(id:String):Dashboard = copy(bubbles=bubbles.filterNot{it.id==id && it.kind!=Kind.MENU},
        keyAssignments=keyAssignments.filterValues{it!=id})
    fun layer(id:String,front:Boolean):Dashboard {
        val b=bubbles.find{it.id==id && it.kind!=Kind.MENU} ?: return this
        val rest=bubbles.filterNot{it.id==id}
        return copy(bubbles=if(front)rest+b else listOf(b)+rest)
    }
    fun addCounter(name: String): Dashboard {
        val c = Counter(name=name)
        return copy(counters=counters+c, bubbles=bubbles+Bubble(kind=Kind.COUNTER,counterId=c.id,x=.5f,y=.2f,width=180,height=100,color=0xFF1D3049))
    }
    fun addRandomGenerator(name:String="Random number",minimum:Long=1,maximum:Long=100):Dashboard {
        require(minimum<=maximum)
        val c=Counter(name=name,start=minimum,value=minimum)
        val display=Bubble(kind=Kind.COUNTER,counterId=c.id,x=.5f,y=.16f,width=220,height=116,color=0xFF1D3049,textSize=48)
        val roll=Bubble(kind=Kind.BUTTON,label="Roll",actions=listOf(Action(c.id,Operation.RANDOM,randomMin=minimum,randomMax=maximum)),x=.5f,y=.68f,width=180,height=180,circle=true,textSize=36)
        return copy(counters=counters+c,bubbles=bubbles+display+roll)
    }
    fun deleteCounter(id: String): Dashboard = copy(counters=counters.filterNot{it.id==id},
        bubbles=bubbles.filterNot{it.kind==Kind.COUNTER && it.counterId==id}.map{it.copy(actions=it.actions.filterNot{a->a.counterId==id || (a.operation==Operation.RANDOM && a.relation!=RandomRelation.INDEPENDENT && a.referenceId==id)})},
        volumeUp=volumeUp.filterNot{it.counterId==id || (it.operation==Operation.RANDOM && it.relation!=RandomRelation.INDEPENDENT && it.referenceId==id)},volumeDown=volumeDown.filterNot{it.counterId==id || (it.operation==Operation.RANDOM && it.relation!=RandomRelation.INDEPENDENT && it.referenceId==id)},undo=emptyList(),redo=emptyList())
    companion object {
        fun starter(): Dashboard {
            val c = Counter(name="Tally")
            return Dashboard(counters=listOf(c),bubbles=listOf(
                Bubble(kind=Kind.COUNTER,counterId=c.id,x=.5f,y=.16f,width=220,height=116,color=0xFF1D3049,textSize=48),
                Bubble(kind=Kind.BUTTON,label="+",actions=listOf(Action(c.id)),x=.5f,y=.68f,width=180,height=180,circle=true,textSize=64),
                Bubble(kind=Kind.BUTTON,label="−",actions=listOf(Action(c.id,amount=-1)),x=.12f,y=.68f,width=64,height=64,color=0xFFAD303C,circle=true),
                Bubble(kind=Kind.MENU,label="☰",x=.98f,y=.02f,width=52,height=52,color=0xFF263A52)
            ))
        }
    }
}
