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
                else CounterScreen(d,editing,{editing=it},::save,error,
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
        if(d != null && d.physical && !editing && hasWindowFocus() && event.repeatCount==0) {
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

@Composable private fun CounterScreen(d: Dashboard, edit: Boolean, setEdit:(Boolean)->Unit, save:(Dashboard)->Boolean, error:String?, export:()->Unit, restore:()->Unit) {
    var menu by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    var add by remember { mutableStateOf(false) }
    val haptic=LocalHapticFeedback.current
    val latest by rememberUpdatedState(d)
    val latestSave by rememberUpdatedState(save)
    BackHandler(edit || menu || selected!=null) { if(selected!=null) selected=null else if(menu) menu=false else setEdit(false) }
    Column(Modifier.fillMaxSize().background(Color(0xFF0B1422)).safeDrawingPadding()) {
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
            d.bubbles.forEach { b ->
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
                    Box(Modifier.zIndex(if(b.kind==Kind.MENU) 10000f else 0f)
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
            TextButton(onClick={
                val c=latest.counters.firstOrNull()
                if(c!=null) save(latest.copy(bubbles=latest.bubbles+Bubble(kind=Kind.BUTTON,label="+",actions=listOf(Action(c.id)),x=.7f,y=.45f)))
                menu=false;setEdit(true)
            },enabled=d.counters.isNotEmpty()) {Text("Add button")}
            Row(verticalAlignment=Alignment.CenterVertically){Text("Haptics",Modifier.weight(1f));Switch(checked=d.haptics,onCheckedChange={save(latest.copy(haptics=it))})}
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
    val b=d.bubbles.find{it.id==selected}
    if(b!=null) BubbleDialog(d,b,edit,{selected=null},{next->if(save(next))selected=null})
}

@Composable private fun BubbleDialog(d:Dashboard,b:Bubble,edit:Boolean,close:()->Unit,save:(Dashboard)->Unit) {
    val c=d.counters.find{it.id==b.counterId}
    var name by remember(b.id){mutableStateOf(c?.name ?: b.label)}
    var value by remember(b.id){mutableStateOf(c?.value?.toString() ?: "")}
    var start by remember(b.id){mutableStateOf(c?.start?.toString() ?: "")}
    var width by remember(b.id){mutableFloatStateOf(b.width.toFloat())}
    var height by remember(b.id){mutableFloatStateOf(b.height.toFloat())}
    var opacity by remember(b.id){mutableFloatStateOf(b.opacity)}
    var textSize by remember(b.id){mutableFloatStateOf(b.textSize.toFloat())}
    var circle by remember(b.id){mutableStateOf(b.circle)}
    var color by remember(b.id){mutableLongStateOf(b.color)}
    var target by remember(b.id){mutableStateOf(b.actions.firstOrNull()?.counterId ?: d.counters.firstOrNull()?.id)}
    var amount by remember(b.id){mutableStateOf(b.actions.firstOrNull()?.amount?.toString() ?: "1")}
    var op by remember(b.id){mutableStateOf(b.actions.firstOrNull()?.operation ?: Operation.ADD)}
    val valid=when(b.kind){Kind.COUNTER->name.isNotBlank() && value.toLongOrNull()!=null && start.toLongOrNull()!=null; Kind.BUTTON->target!=null && amount.toLongOrNull()!=null; Kind.MENU->true}
    AlertDialog(onDismissRequest=close,title={Text(if(edit)"Configure bubble" else "Counter value")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            if(b.kind==Kind.COUNTER){
                OutlinedTextField(name,{name=it},label={Text("Name")},singleLine=true,enabled=edit)
                OutlinedTextField(value,{value=it},label={Text("Current value")},singleLine=true)
                OutlinedTextField(start,{start=it},label={Text("Starting value")},singleLine=true,enabled=edit)
                TextButton(onClick={save(d.apply(listOf(Action(c!!.id,Operation.RESET))))}){Text("Reset to starting value")}
            }
            if(edit && b.kind==Kind.BUTTON){
                OutlinedTextField(name,{name=it},label={Text("Label")},singleLine=true)
                Text("Assigned counter")
                d.counters.forEach{Row(verticalAlignment=Alignment.CenterVertically){RadioButton(selected=target==it.id,onClick={target=it.id});Text(it.name)}}
                Operation.entries.forEach{Row(verticalAlignment=Alignment.CenterVertically){RadioButton(selected=op==it,onClick={op=it});Text(it.name)}}
                OutlinedTextField(amount,{amount=it},label={Text("Amount (negative for decrement)")},singleLine=true)
            }
            if(edit){
                Text("Width");Slider(width,{width=it},valueRange=48f..320f)
                Text("Height");Slider(height,{height=it},valueRange=48f..320f)
                Text("Opacity");Slider(opacity,{opacity=it},valueRange=.2f..1f)
                Text("Text size");Slider(textSize,{textSize=it},valueRange=12f..72f)
                Row(verticalAlignment=Alignment.CenterVertically){Text("Circular shape",Modifier.weight(1f));Switch(circle,{circle=it})}
                Row{listOf(0xFF175CA7,0xFFAD303C,0xFF1D3049,0xFF121212).forEach{v->Box(Modifier.padding(4.dp).size(40.dp).clip(CircleShape).background(Color(v.toInt())).clickable{color=v},contentAlignment=Alignment.Center){if(color==v)Text("✓",color=Color.White)}}}
            }
        }
    },confirmButton={TextButton(enabled=valid,onClick={
        var next=d
        if(c!=null) {
            next=d.apply(listOf(Action(c.id,Operation.SET,value.toLong())))
            if(edit) next=next.copy(counters=next.counters.map{if(it.id==c.id)it.copy(name=name.trim().take(80),start=it.clamp(start.toLong())) else it})
        }
        if(edit) next=next.copy(bubbles=next.bubbles.map{if(it.id!=b.id)it else it.copy(width=width.toInt(),height=height.toInt(),opacity=opacity,textSize=textSize.toInt(),circle=circle,color=color,label=if(b.kind==Kind.BUTTON)name.take(32) else b.label,actions=if(b.kind==Kind.BUTTON)listOf(Action(target!!,op,amount.toLong()))else b.actions)})
        save(next)
    }){Text("Save")}},dismissButton={TextButton(onClick=close){Text("Cancel")}})
}
