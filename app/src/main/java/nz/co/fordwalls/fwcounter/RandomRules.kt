package nz.co.fordwalls.fwcounter

import java.math.BigInteger
import kotlin.random.Random
import kotlinx.serialization.Serializable

@Serializable enum class RandomRelation(val title:String,val distance:Boolean=false){
    INDEPENDENT("Independent"), LESS("Less than"), GREATER("Greater than"),
    AT_MOST("Less than or equal"), AT_LEAST("Greater than or equal"),
    SAME("Same as"), WITHIN("Within distance",true),
    EXACT_ABOVE("Exactly this much higher",true), EXACT_BELOW("Exactly this much lower",true),
    MIN_ABOVE("At least this much higher",true), MIN_BELOW("At least this much lower",true)
}
class RandomRuleException(message:String):IllegalArgumentException(message)

/** Integer difference constraints. BigInteger prevents overflow at signed Long boundaries.
 * Every chosen value has a feasible extension to the remaining variables. Sampling
 * is conditional in action order, not uniform over all possible joint tuples. */
internal class RandomPlan(private val counters:List<Counter>,private val actions:List<Action>){
    private val targets=actions.map{it.counterId}
    private val nodes=(targets+actions.mapNotNull{if(it.relation!=RandomRelation.INDEPENDENT)it.referenceId else null}).distinct()
    private val n=nodes.size+1
    private val d=Array(n){i->Array<BigInteger?>(n){j->if(i==j)BigInteger.ZERO else null}}
    private fun fail():Nothing=throw RandomRuleException("Random rules have no possible result. Check ranges and relationships.")
    private fun index(id:String)=nodes.indexOf(id).let{if(it<0)fail()else it+1}
    private fun edge(from:Int,to:Int,max:BigInteger){val old=d[from][to];if(old==null || max<old)d[from][to]=max}
    private fun bi(v:Long)=BigInteger.valueOf(v)
    private fun bound(i:Int,lo:Long,hi:Long){
        if(lo>hi)fail()
        edge(0,i,bi(hi));edge(i,0,bi(lo).negate())
    }
    init {
        if(actions.size>32 || targets.distinct().size!=targets.size)throw RandomRuleException("Linked rolls need distinct targets and at most 32 consecutive random actions.")
        for(id in nodes){
            val c=counters.firstOrNull{it.id==id}?:throw RandomRuleException("A linked counter is missing.")
            val a=actions.firstOrNull{it.counterId==id}
            if(a==null)bound(index(id),c.value,c.value)
            else bound(index(id),maxOf(a.randomMin,c.minimum?:Long.MIN_VALUE),minOf(a.randomMax,c.maximum?:Long.MAX_VALUE))
        }
        actions.forEach{a->
            if(a.relation!=RandomRelation.INDEPENDENT){
                val ref=a.referenceId?:fail()
                if(ref==a.counterId || a.distance<0)fail()
                val x=index(a.counterId);val y=index(ref);val k=bi(a.distance)
                // x-y <= c is an edge y -> x.
                fun upper(v:BigInteger)=edge(y,x,v)
                fun lower(v:BigInteger)=edge(x,y,v.negate())
                when(a.relation){
                    RandomRelation.INDEPENDENT->Unit
                    RandomRelation.LESS->upper(BigInteger.ONE.negate())
                    RandomRelation.GREATER->lower(BigInteger.ONE)
                    RandomRelation.AT_MOST->upper(BigInteger.ZERO)
                    RandomRelation.AT_LEAST->lower(BigInteger.ZERO)
                    RandomRelation.SAME->{upper(BigInteger.ZERO);lower(BigInteger.ZERO)}
                    RandomRelation.WITHIN->{upper(k);lower(k.negate())}
                    RandomRelation.EXACT_ABOVE->{upper(k);lower(k)}
                    RandomRelation.EXACT_BELOW->{upper(k.negate());lower(k.negate())}
                    RandomRelation.MIN_ABOVE->lower(k)
                    RandomRelation.MIN_BELOW->upper(k.negate())
                }
            }
        }
        for(k in 0 until n)for(i in 0 until n){
            val ik=d[i][k]?:continue
            for(j in 0 until n){val kj=d[k][j]?:continue;edge(i,j,ik+kj)}
        }
        if((0 until n).any{d[it][it]!!.signum()<0})fail()
    }
    private fun tighten(from:Int,to:Int,cost:BigInteger){
        val back=d[to][from]
        if(back!=null && (back+cost).signum()<0)fail()
        val left=Array(n){d[it][from]}
        val right=d[to].copyOf()
        for(i in 0 until n){val a=left[i]?:continue
            for(j in 0 until n){val b=right[j]?:continue;edge(i,j,a+cost+b)}
        }
    }
    fun sample(random:Random):List<RandomRoll>{
        return actions.map{a->
            val i=index(a.counterId)
            val lo=d[i][0]!!.negate().longValueExact()
            val hi=d[0][i]!!.longValueExact()
            val value=randomInclusive(lo,hi,random)
            tighten(0,i,bi(value));tighten(i,0,bi(value).negate())
            RandomRoll(counters.first{it.id==a.counterId}.name.take(80),lo,hi,value)
        }
    }
}

internal fun randomRulesError(counters:List<Counter>,actions:List<Action>):String?{
    return try{
        // Validate linked runs only. External references may change at runtime, so
        // for editor validation permit any value allowed by their counter bounds.
        var i=0
        while(i<actions.size){
            if(actions[i].operation!=Operation.RANDOM){i++;continue}
            val start=i
            while(i<actions.size && actions[i].operation==Operation.RANDOM)i++
            val group=actions.subList(start,i)
            if(group.any{it.relation!=RandomRelation.INDEPENDENT}){
                val targetIds=group.map{it.counterId}.toSet()
                val refs=group.mapNotNull{it.referenceId}.filter{it !in targetIds}.distinct()
                // A reference outside the group uses its actual value at execution.
                // Do not reject it merely because its current value is unsuitable.
                val flexible=refs.mapNotNull{id->counters.firstOrNull{it.id==id}?.let{c->
                    Action(c.id,Operation.RANDOM,randomMin=c.minimum?:Long.MIN_VALUE,randomMax=c.maximum?:Long.MAX_VALUE)}}
                RandomPlan(counters,group+flexible)
            }
        }
        null
    }catch(e:RandomRuleException){e.message}
}
