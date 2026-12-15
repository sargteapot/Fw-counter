package nz.co.fordwalls.fwcounter

import kotlinx.serialization.Serializable

@Serializable data class Profile(val id:String=newId(),val name:String,val dashboard:Dashboard) {
    init { require(id.isNotBlank() && name.isNotBlank() && name.length<=80) }
}
@Serializable data class ProfileLibrary(val schema:Int=2,val activeId:String,val profiles:List<Profile>) {
    init { require(schema==2 && profiles.size in 1..30 && profiles.map{it.id}.distinct().size==profiles.size && profiles.any{it.id==activeId}) }
    val active:Profile get()=profiles.first{it.id==activeId}
    fun update(d:Dashboard)=copy(profiles=profiles.map{if(it.id==activeId)it.copy(dashboard=d)else it})
    fun select(id:String)=copy(activeId=id)
    fun add(name:String,d:Dashboard):ProfileLibrary {
        val p=Profile(name=name.trim(),dashboard=d)
        return copy(activeId=p.id,profiles=profiles+p)
    }
    fun rename(id:String,name:String)=copy(profiles=profiles.map{if(it.id==id)it.copy(name=name.trim())else it})
    fun remove(id:String):ProfileLibrary {
        if(profiles.size==1)return this
        val left=profiles.filterNot{it.id==id}
        return copy(profiles=left,activeId=if(activeId==id)left.first().id else activeId)
    }
    companion object {
        fun fromLegacy(d:Dashboard):ProfileLibrary {
            val p=Profile(name="My dashboard",dashboard=d)
            return ProfileLibrary(activeId=p.id,profiles=listOf(p))
        }
    }
}
enum class Preset(val title:String,val description:String) {
    TALLY("Simple tally","Large plus and smaller minus buttons"),
    LOADING("Loading tracker","Loaded and remaining; one press updates both"),
    TWO("Two independent counters","Separate plus and minus controls"),
    RANDOM("Random number generator","One result display and a Roll button; range 1–100"),
    BLANK("Blank canvas","Just the floating menu");
    fun create():Dashboard {
        if(this==TALLY)return Dashboard.starter()
        val menu=Bubble(kind=Kind.MENU,label="☰",x=.98f,y=.02f,width=52,height=52,color=0xFF263A52)
        if(this==BLANK)return Dashboard(counters=emptyList(),bubbles=listOf(menu))
        if(this==RANDOM)return Dashboard(counters=emptyList(),bubbles=listOf(menu)).addRandomGenerator()
        val a=Counter(name=if(this==LOADING)"Loaded" else "Counter A",minimum=if(this==LOADING)0 else null,maximum=if(this==LOADING)10 else null)
        val b=Counter(name=if(this==LOADING)"Remaining" else "Counter B",start=if(this==LOADING)10 else 0,value=if(this==LOADING)10 else 0,minimum=if(this==LOADING)0 else null,maximum=if(this==LOADING)10 else null)
        fun display(c:Counter,x:Float)=Bubble(kind=Kind.COUNTER,counterId=c.id,x=x,y=.18f,width=142,height=96,color=0xFF1D3049,textSize=38)
        fun button(label:String,actions:List<Action>,x:Float,y:Float,red:Boolean=false)=Bubble(kind=Kind.BUTTON,label=label,actions=actions,x=x,y=y,width=if(this==LOADING)145 else 88,height=76,color=if(red)0xFFAD303C else 0xFF175CA7,textSize=22)
        val controls=if(this==LOADING)listOf(
            button("Load",listOf(Action(a.id),Action(b.id,amount=-1)),.5f,.52f),
            button("Unload",listOf(Action(a.id,amount=-1),Action(b.id)),.5f,.75f,true),
            button("Reset",listOf(Action(a.id,Operation.RESET),Action(b.id,Operation.RESET)),.5f,.98f)
        )else listOf(button("+ A",listOf(Action(a.id)),.1f,.55f),button("− A",listOf(Action(a.id,amount=-1)),.1f,.8f,true),button("+ B",listOf(Action(b.id)),.9f,.55f),button("− B",listOf(Action(b.id,amount=-1)),.9f,.8f,true))
        return Dashboard(counters=listOf(a,b),bubbles=listOf(display(a,0f),display(b,1f))+controls+menu)
    }
}
