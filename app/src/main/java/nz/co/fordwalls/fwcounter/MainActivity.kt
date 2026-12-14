package nz.co.fordwalls.fwcounter

import android.os.Bundle
import android.content.Context
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.zIndex
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString

class MainActivity : ComponentActivity() {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = false }
    private val prefs by lazy { getSharedPreferences("dashboard", Context.MODE_PRIVATE) }
    private var dashboard by mutableStateOf<Dashboard?>(null)
    private var error by mutableStateOf<String?>(null)
    private var editing by mutableStateOf(false)
    private var configuring by mutableStateOf(false)
    private var pendingRestore by mutableStateOf<Dashboard?>(null)
    private val exportFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if(uri != null) {
            try {
                val current=dashboard ?: error("No readable dashboard")
                val stream=contentResolver.openOutputStream(uri,"wt") ?: error("Cannot open file")
                stream.use { it.write(json.encodeToString(current).toByteArray(Charsets.UTF_8)) }
                error=null
            } catch (_:Exception) { error="Backup failed. Check storage and try again." }
        }
    }
    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null) {
            try {
                val input=contentResolver.openInputStream(uri) ?: error("Cannot read file")
                val bytes=input.use { stream ->
                    val output=java.io.ByteArrayOutputStream()
                    val buffer=ByteArray(8192)
                    while(true) {
                        val n=stream.read(buffer)
                        if(n<0) break
                        require(output.size()+n<=2_000_000)
                        output.write(buffer,0,n)
                    }
                    output.toByteArray()
                }
                pendingRestore=json.decodeFromString<Dashboard>(bytes.toString(Charsets.UTF_8))
            } catch (_:Exception) { error="Invalid, oversized or unsupported backup. Nothing changed." }
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try { dashboard = prefs.getString("state",null)?.let { json.decodeFromString<Dashboard>(it) } ?: Dashboard.starter() }
        catch (_: Exception) { error="Saved data cannot be read. It has not been overwritten." }
        setContent {
            MaterialTheme(colorScheme=darkColorScheme(primary=Color(0xFF91C8FF),background=Color(0xFF0B1422),surface=Color(0xFF152437))) {
                val d=dashboard
                if(d==null) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),contentAlignment=Alignment.Center) { Text(error ?: "Loading…",color=Color.White) }
                else CounterScreen(d,editing,{editing=it},::save,error,{configuring=it},
                    {exportFile.launch("FW-Counter-backup.json")},{importFile.launch(arrayOf("application/json","text/plain","application/octet-stream"))})
                pendingRestore?.let { candidate ->
                    AlertDialog(onDismissRequest={pendingRestore=null},title={Text("Replace dashboard?")},
                        text={Text("This replaces current counters and layout. Export a backup first if you need to retain them.")},
                        confirmButton={TextButton(onClick={if(save(candidate))pendingRestore=null}){Text("Restore")}},
                        dismissButton={TextButton(onClick={pendingRestore=null}){Text("Cancel")}})
                }
            }
        }
    }
    private fun save(d: Dashboard): Boolean {
        return try {
            if(!prefs.edit().putString("state",json.encodeToString(d)).commit()) { error="Save failed; change not applied."; false }
            else { dashboard=d; error=null; true }
        } catch (_:Exception) { error="Save failed; change not applied."; false }
    }
    private val consumedVolumeKeys = mutableSetOf<Int>()
    private fun volumeActions(keyCode: Int, d: Dashboard) = when(keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP -> d.volumeUp
        KeyEvent.KEYCODE_VOLUME_DOWN -> d.volumeDown
        else -> emptyList()
    }
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if(keyCode in consumedVolumeKeys) return true
        val d=dashboard
        if(d != null && d.physical && !editing && !configuring && pendingRestore==null && hasWindowFocus() && event.repeatCount==0) {
            val actions=volumeActions(keyCode,d)
            if(actions.isNotEmpty()) {
                consumedVolumeKeys.add(keyCode)
                save(d.apply(actions))
                return true
            }
        }
        return super.onKeyDown(keyCode,event)
    }
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if(consumedVolumeKeys.remove(keyCode)) return true
        return super.onKeyUp(keyCode,event)
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if(!hasFocus) consumedVolumeKeys.clear()
    }
}

@Composable private fun CounterScreen(d: Dashboard, edit: Boolean, setEdit:(Boolean)->Unit, save:(Dashboard)->Boolean, error:String?, setConfiguring:(Boolean)->Unit, export:()->Unit, restore:()->Unit) {
    var menu by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    var add by remember { mutableStateOf(false) }
    var volume by remember { mutableStateOf(false) }
    SideEffect { setConfiguring(menu || selected!=null || add || volume) }
    val haptic=LocalHapticFeedback.current
    val latest by rememberUpdatedState(d)
    val latestSave by rememberUpdatedState(save)
    BackHandler(edit || menu || selected!=null || add || volume) { if(volume) volume=false else if(add) add=false else if(selected!=null) selected=null else if(menu) menu=false else setEdit(false) }
    Column(Modifier.fillMaxSize().background(when(d.theme){"Mustang"->Color(0xFF241016);"Midnight"->Color(0xFF101010);else->Color(0xFF0B1422)}).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
            Text("FW",color=Color(0xFF91C8FF),fontWeight=FontWeight.Black,fontSize=22.sp)
            Spacer(Modifier.width(8.dp)); Text("COUNTER",color=Color.White,fontWeight=FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(if(edit) "EDITING" else "LOCKED",color=if(edit) Color(0xFFFFA8A8) else Color(0xFF91C8FF),fontSize=11.sp)
            TextButton(onClick={menu=true}) { Text("Menu") }
        }
        if(error!=null) Text(error,color=Color(0xFFFFA8A8),modifier=Modifier.padding(12.dp))
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(8.dp)) {
            val density=LocalDensity.current
            val availableW=maxWidth
            val availableH=maxHeight
            d.bubbles.forEachIndexed { index,b ->
                key(b.id) {
                    val w=b.width.dp.coerceAtMost(availableW)
                    val h=b.height.dp.coerceAtMost(availableH)
                    val travelX=(availableW-w).coerceAtLeast(0.dp)
                    val travelY=(availableH-h).coerceAtLeast(0.dp)
                    val px=with(density){travelX.toPx()}; val py=with(density){travelY.toPx()}
                    var dragX by remember(b.x,edit) { mutableFloatStateOf(b.x) }
                    var dragY by remember(b.y,edit) { mutableFloatStateOf(b.y) }
                    val shape=if(b.circle) CircleShape else RoundedCornerShape(20.dp)
                    val content=when(b.kind) { Kind.COUNTER -> d.counters.find{it.id==b.counterId}?.value?.toString() ?: "—"; else -> b.label }
                    val action: () -> Unit = {
                        val current=latest
                        if(edit) selected=b.id else when(b.kind) {
                            Kind.MENU -> menu=true
                            Kind.COUNTER -> selected=b.id
                            Kind.BUTTON -> { if(latestSave(current.apply(b.actions)) && current.haptics) haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                        }
                    }
                    Box(Modifier.zIndex(if(b.kind==Kind.MENU) 10000f else index.toFloat())
                        .offset { IntOffset((px*dragX).toInt(),(py*dragY).toInt()) }.size(w,h)
                        .then(if(edit) Modifier.pointerInput(b.id,px,py) {
                            detectDragGestures(onDragEnd={latestSave(latest.move(b.id,dragX,dragY))},onDragCancel={
                                val old=latest.bubbles.firstOrNull{it.id==b.id}; if(old!=null){dragX=old.x;dragY=old.y}
                            }) { change, amount ->
                                change.consume()
                                if(px>0) dragX=(dragX+amount.x/px).coerceIn(0f,1f)
                                if(py>0) dragY=(dragY+amount.y/py).coerceIn(0f,1f)
                            }
                        } else Modifier)
                        .clip(shape).background(Color(b.color.toInt()).copy(alpha=b.opacity))
                        .clickable(onClick=action),contentAlignment=Alignment.Center) {
                        Column(horizontalAlignment=Alignment.CenterHorizontally,modifier=Modifier.padding(4.dp)) {
                            if(b.kind==Kind.COUNTER) Text(d.counters.find{it.id==b.counterId}?.name ?: "",color=Color.White,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                            Text(content,color=Color.White,fontSize=b.textSize.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(10.dp),horizontalArrangement=Arrangement.SpaceEvenly) {
            TextButton(onClick={save(latest.undoLast())},enabled=d.undo.isNotEmpty()) {Text("Undo")}
            TextButton(onClick={setEdit(!edit)}) {Text(if(edit) "Lock layout" else "Edit layout")}
        }
    }
    if(menu) AlertDialog(onDismissRequest={menu=false},title={Text("Control panel")},text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            TextButton(onClick={setEdit(!edit);menu=false}) {Text(if(edit)"Lock layout" else "Edit layout")}
            TextButton(onClick={menu=false;add=true}) {Text("Add counter")}
            val hidden=latest.counters.filter{c->latest.bubbles.none{it.kind==Kind.COUNTER && it.counterId==c.id}}
            hidden.forEach{c->TextButton(onClick={
                if(save(latest.copy(bubbles=latest.bubbles+Bubble(kind=Kind.COUNTER,counterId=c.id,x=.5f,y=.2f,width=180,height=100,color=0xFF1D3049)))){menu=false;setEdit(true)}
            }){Text("Restore display: "+c.name)}}
            TextButton(onClick={
                val c=latest.counters.firstOrNull()
                if(c!=null) save(latest.copy(bubbles=latest.bubbles+Bubble(kind=Kind.BUTTON,label="+",actions=listOf(Action(c.id)),x=.7f,y=.45f)))
                menu=false;setEdit(true)
            },enabled=d.counters.isNotEmpty()) {Text("Add button")}
            Row(verticalAlignment=Alignment.CenterVertically){Text("Haptics",Modifier.weight(1f));Switch(checked=d.haptics,onCheckedChange={save(latest.copy(haptics=it))})}
            Row(verticalAlignment=Alignment.CenterVertically){Text("Snap positions",Modifier.weight(1f));Switch(d.snap,{save(latest.copy(snap=it))})}
            Text("Dashboard theme")
            Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){listOf("Falcon","Mustang","Midnight").forEach{theme->FilterChip(d.theme==theme,{save(latest.copy(theme=theme))},{Text(theme,fontSize=11.sp)},modifier=Modifier.weight(1f))}}
            TextButton(onClick={menu=false;volume=true}){Text("Volume button controls")}
            Text("Volume control: "+if(d.physical)"enabled" else "disabled",fontSize=12.sp)
            TextButton(onClick={
                val m=latest.bubbles.first{it.kind==Kind.MENU};save(latest.move(m.id,.98f,.02f));menu=false
            }){Text("Recover floating menu")}
            TextButton(onClick={menu=false;export()}){Text("Export backup")}
            TextButton(onClick={menu=false;restore()}){Text("Restore backup")}
            Text("Preview • "+BuildConfig.VERSION_NAME+" • build "+BuildConfig.VERSION_CODE)
        }
    },confirmButton={TextButton(onClick={menu=false}){Text("Close")}})
    if(add) {
        var name by remember {mutableStateOf("")}
        AlertDialog(onDismissRequest={add=false},title={Text("New counter")},text={OutlinedTextField(name,{name=it},label={Text("Name")},singleLine=true)},
            confirmButton={TextButton(enabled=name.isNotBlank(),onClick={if(save(latest.addCounter(name.trim().take(80)))){add=false;setEdit(true)}}){Text("Add")}},
            dismissButton={TextButton(onClick={add=false}){Text("Cancel")}})
    }
    if(volume) VolumeDialog(d,{volume=false},{next->if(save(next))volume=false})
    val b=d.bubbles.find{it.id==selected}
    if(b!=null) BubbleDialog(d,b,edit,{selected=null},{next->if(save(next))selected=null})
}

private data class DraftAction(val id:String=newId(),val target:String,val op:Operation=Operation.ADD,val amount:String="1",val step:Boolean=false) {
    fun valid(counters:List<Counter>)=counters.any{it.id==target} && (op==Operation.RESET || (op==Operation.ADD && step) || amount.toLongOrNull()!=null)
    fun action()=Action(target,op,if(op==Operation.RESET)0 else if(op==Operation.ADD && step)if(amount=="-1")-1 else 1 else amount.toLong(),op==Operation.ADD && step)
}
private fun List<Action>.drafts()=map{DraftAction(target=it.counterId,op=it.operation,amount=it.amount.toString(),step=it.useStep)}
@Composable private fun ActionEditor(counters:List<Counter>,actions:List<DraftAction>,change:(List<DraftAction>)->Unit) {
    if(actions.isEmpty()) Text("No assigned actions",color=MaterialTheme.colorScheme.onSurfaceVariant)
    actions.forEachIndexed { index,a ->
        key(a.id) {
            fun update(n:DraftAction){change(actions.map{if(it.id==a.id)n else it})}
            var expanded by remember{mutableStateOf(false)}
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Text("Action ${index+1}",Modifier.weight(1f),fontWeight=FontWeight.SemiBold)
                        TextButton(onClick={change(actions.filterNot{it.id==a.id})}){Text("Remove")}
                    }
                    Box {
                        OutlinedButton(onClick={expanded=true},modifier=Modifier.fillMaxWidth()){Text(counters.find{it.id==a.target}?.name?:"Select counter")}
                        DropdownMenu(expanded,{expanded=false}){counters.forEach{c->DropdownMenuItem(text={Text(c.name)},onClick={update(a.copy(target=c.id));expanded=false})}}
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){Operation.entries.forEach{op->
                        FilterChip(a.op==op,{update(a.copy(op=op))},{Text(when(op){Operation.ADD->"Add";Operation.SET->"Set";Operation.RESET->"Reset"},fontSize=12.sp)})
                    }}
                    if(a.op==Operation.ADD){
                        Row(verticalAlignment=Alignment.CenterVertically){Text("Use counter step",Modifier.weight(1f));Switch(a.step,{update(a.copy(step=it,amount=if(it && a.amount.startsWith("-"))"-1" else if(it)"1" else a.amount))})}
                    }
                    if(a.op==Operation.ADD && a.step){
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){FilterChip(a.amount!="-1",{update(a.copy(amount="1"))},{Text("Increment")});FilterChip(a.amount=="-1",{update(a.copy(amount="-1"))},{Text("Decrement")})}
                    }else if(a.op!=Operation.RESET) OutlinedTextField(a.amount,{update(a.copy(amount=it.take(20)))},label={Text(if(a.op==Operation.ADD)"Signed amount" else "Set value")},singleLine=true,isError=a.amount.toLongOrNull()==null)
                    if(actions.size>1)Row{
                        TextButton(enabled=index>0,onClick={val n=actions.toMutableList();val old=n.removeAt(index);n.add(index-1,old);change(n)}){Text("Earlier")}
                        TextButton(enabled=index<actions.lastIndex,onClick={val n=actions.toMutableList();val old=n.removeAt(index);n.add(index+1,old);change(n)}){Text("Later")}
                    }
                }
            }
        }
    }
    TextButton(enabled=counters.isNotEmpty() && actions.size<32,onClick={change(actions+DraftAction(target=counters.first().id))}){Text("+ Add action")}
}
@Composable private fun VolumeDialog(d:Dashboard,close:()->Unit,save:(Dashboard)->Unit){
    var enabled by remember{mutableStateOf(d.physical)}
    var up by remember{mutableStateOf(d.volumeUp.drafts())}
    var down by remember{mutableStateOf(d.volumeDown.drafts())}
    AlertDialog(onDismissRequest=close,title={Text("Volume button controls")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){Text("Enable while dashboard is locked",Modifier.weight(1f));Switch(enabled,{enabled=it})}
            Text("Assigned keys count once per press. Unassigned keys and keys outside the active dashboard retain normal volume control.")
            Text("Volume up",fontWeight=FontWeight.Bold);ActionEditor(d.counters,up,{up=it})
            HorizontalDivider()
            Text("Volume down",fontWeight=FontWeight.Bold);ActionEditor(d.counters,down,{down=it})
        }
    },confirmButton={TextButton(enabled=(up+down).all{it.valid(d.counters)},onClick={save(d.copy(physical=enabled,volumeUp=up.map{it.action()},volumeDown=down.map{it.action()}))}){Text("Save")}},dismissButton={TextButton(onClick=close){Text("Cancel")}})
}

@Composable private fun BubbleDialog(d:Dashboard,b:Bubble,edit:Boolean,close:()->Unit,save:(Dashboard)->Unit) {
    val c=d.counters.find{it.id==b.counterId}
    var name by remember(b.id){mutableStateOf(c?.name ?: b.label)}
    var value by remember(b.id){mutableStateOf(c?.value?.toString() ?: "")}
    var start by remember(b.id){mutableStateOf(c?.start?.toString() ?: "")}
    var step by remember(b.id){mutableStateOf(c?.step?.toString() ?: "1")}
    var minimum by remember(b.id){mutableStateOf(c?.minimum?.toString() ?: "")}
    var maximum by remember(b.id){mutableStateOf(c?.maximum?.toString() ?: "")}
    var width by remember(b.id){mutableFloatStateOf(b.width.toFloat())}
    var height by remember(b.id){mutableFloatStateOf(b.height.toFloat())}
    var opacity by remember(b.id){mutableFloatStateOf(b.opacity)}
    var textSize by remember(b.id){mutableFloatStateOf(b.textSize.toFloat())}
    var circle by remember(b.id){mutableStateOf(b.circle)}
    var color by remember(b.id){mutableLongStateOf(b.color)}
    var actions by remember(b.id){mutableStateOf(b.actions.drafts())}
    var remove by remember{mutableStateOf(false)}
    var removeCounter by remember{mutableStateOf(false)}
    val min=minimum.toLongOrNull();val max=maximum.toLongOrNull()
    val validBounds=(minimum.isBlank()||min!=null)&&(maximum.isBlank()||max!=null)&&(min==null||max==null||min<=max)
    val valid=when(b.kind){Kind.COUNTER->name.isNotBlank() && value.toLongOrNull()!=null && (!edit || (start.toLongOrNull()!=null && (step.toLongOrNull()?:0)>0 && validBounds)); Kind.BUTTON->actions.all{it.valid(d.counters)}; Kind.MENU->true}
    AlertDialog(onDismissRequest=close,title={Text(if(edit)"Configure bubble" else "Counter value")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            if(b.kind==Kind.COUNTER){
                OutlinedTextField(name,{name=it.take(80)},label={Text("Name")},singleLine=true,enabled=edit)
                OutlinedTextField(value,{value=it.take(20)},label={Text("Current value")},singleLine=true)
                if(edit){
                    OutlinedTextField(start,{start=it.take(20)},label={Text("Starting value")},singleLine=true)
                    OutlinedTextField(step,{step=it.take(20)},label={Text("Step (positive)")},singleLine=true)
                    OutlinedTextField(minimum,{minimum=it.take(20)},label={Text("Minimum (optional)")},singleLine=true)
                    OutlinedTextField(maximum,{maximum=it.take(20)},label={Text("Maximum (optional)")},singleLine=true)
                    if(!validBounds)Text("Check limits: minimum must not exceed maximum.",color=MaterialTheme.colorScheme.error)
                    Text("Values outside limits are clamped when saved.",fontSize=12.sp)
                }
                TextButton(onClick={value=start}){Text("Reset to starting value")}
            }
            if(edit && b.kind==Kind.BUTTON){
                OutlinedTextField(name,{name=it.take(32)},label={Text("Label")},singleLine=true)
                Text("Actions execute in order and undo together.",fontSize=12.sp)
                ActionEditor(d.counters,actions,{actions=it})
            }
            if(edit){
                Text("Width");Slider(width,{width=it},valueRange=48f..400f)
                Text("Height");Slider(height,{height=it},valueRange=48f..400f)
                Text("Opacity");Slider(opacity,{opacity=it},valueRange=.2f..1f)
                Text("Text size");Slider(textSize,{textSize=it},valueRange=12f..72f)
                Row(verticalAlignment=Alignment.CenterVertically){Text("Circular shape",Modifier.weight(1f));Switch(circle,{circle=it})}
                Row{listOf(0xFF175CA7,0xFFAD303C,0xFF1D3049,0xFF121212,0xFF247B58).forEach{v->Box(Modifier.padding(3.dp).size(34.dp).clip(CircleShape).background(Color(v.toInt())).clickable{color=v},contentAlignment=Alignment.Center){if(color==v)Text("✓",color=Color.White)}}}
                if(b.kind!=Kind.MENU){
                    Text("Layout tools (apply immediately)",fontSize=12.sp)
                    Row{TextButton(onClick={save(d.layer(b.id,true))}){Text("To front")};TextButton(onClick={save(d.layer(b.id,false))}){Text("To back")}}
                    TextButton(onClick={save(d.duplicateBubble(b.id))}){Text("Duplicate bubble")}
                    TextButton(onClick={remove=true}){Text("Remove bubble")}
                    if(c!=null)TextButton(onClick={removeCounter=true}){Text("Delete counter and assignments",color=MaterialTheme.colorScheme.error)}
                }
            }
        }
    },confirmButton={TextButton(enabled=valid,onClick={
        var next=d
        if(c!=null) {
            if(edit){
                fun clamp(n:Long)=n.coerceAtLeast(min?:Long.MIN_VALUE).coerceAtMost(max?:Long.MAX_VALUE)
                val configured=c.copy(name=name.trim(),start=clamp(start.toLong()),step=step.toLong(),minimum=min,maximum=max,value=clamp(value.toLong()))
                val history=if(configured.value!=c.value)(d.undo+listOf(d.counters.associate{it.id to it.value})).takeLast(100)else d.undo
                next=d.copy(counters=d.counters.map{if(it.id==c.id)configured else it},undo=history)
            } else next=d.apply(listOf(Action(c.id,Operation.SET,value.toLong())))
        }
        if(edit) next=next.copy(bubbles=next.bubbles.map{if(it.id!=b.id)it else it.copy(width=width.toInt(),height=height.toInt(),opacity=opacity,textSize=textSize.toInt(),circle=circle,color=color,label=if(b.kind==Kind.BUTTON)name else b.label,actions=if(b.kind==Kind.BUTTON)actions.map{it.action()}else b.actions)})
        save(next)
    }){Text("Save")}},dismissButton={TextButton(onClick=close){Text("Cancel")}})
    if(remove || removeCounter)AlertDialog(onDismissRequest={remove=false;removeCounter=false},title={Text(if(removeCounter)"Delete counter?" else "Remove bubble?")},text={Text(if(removeCounter)"This removes the counter and all its assigned actions." else "The counter and its value are retained when removing only its display bubble.")},confirmButton={TextButton(onClick={save(if(removeCounter && c!=null)d.deleteCounter(c.id)else d.removeBubble(b.id))}){Text("Remove")}},dismissButton={TextButton(onClick={remove=false;removeCounter=false}){Text("Cancel")}})
}
