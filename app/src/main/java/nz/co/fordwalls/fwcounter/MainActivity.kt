package nz.co.fordwalls.fwcounter

import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.Executors
import android.content.Context
import android.view.KeyEvent
import android.media.AudioManager
import android.media.ToneGenerator
import android.media.session.MediaSession
import android.media.session.PlaybackState
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.geometry.Offset
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import androidx.compose.animation.core.spring
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.ui.graphics.graphicsLayer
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
    private var library by mutableStateOf<ProfileLibrary?>(null)
    private val dashboard:Dashboard? get()=library?.active?.dashboard
    private var error by mutableStateOf<String?>(null)
    private var editing by mutableStateOf(false)
    private var configuring by mutableStateOf(false)
    private var pendingRestore by mutableStateOf<ProfileLibrary?>(null)
    private var pendingLegacy by mutableStateOf<Dashboard?>(null)
    private var tone:ToneGenerator?=null
    private var toneVolume=-1
    private var learning by mutableStateOf(false)
    private var learnedKey by mutableStateOf<Int?>(null)
    private var learningBubble by mutableStateOf<String?>(null)
    private var foreground=false
    private var mediaSession:MediaSession?=null
    private var mediaMask=-1L
    private val heldKeys=mutableSetOf<Pair<Int,Int>>()
    private val updateIo=Executors.newSingleThreadExecutor()
    private var updateOpen by mutableStateOf(false)
    private var updateBusy by mutableStateOf(false)
    private var updateMessage by mutableStateOf("Check for a newer official release.")
    private var updateOffer by mutableStateOf<UpdateOffer?>(null)
    private var updateFile by mutableStateOf<File?>(null)
    private var updateProgress by mutableIntStateOf(-1)
    private var checkOnLaunch by mutableStateOf(false)
    private val exportFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if(uri != null) {
            try {
                val current=library ?: error("No readable dashboards")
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
                val raw=bytes.toString(Charsets.UTF_8)
                val root=json.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject ?: error("Invalid backup")
                if(root.containsKey("profiles")) pendingRestore=json.decodeFromString<ProfileLibrary>(raw)
                else { val legacy=json.decodeFromString<Dashboard>(raw); if(library==null)pendingRestore=ProfileLibrary.fromLegacy(legacy)else pendingLegacy=legacy }
            } catch (_:Exception) { error="Invalid, oversized or unsupported backup. Nothing changed." }
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prepareMediaSession()
        checkOnLaunch=prefs.getBoolean("update-on-launch",false)
        try {
            val saved=prefs.getString("profiles-v2",null)
            library=if(saved!=null)json.decodeFromString<ProfileLibrary>(saved)
                else ProfileLibrary.fromLegacy(prefs.getString("state",null)?.let { json.decodeFromString<Dashboard>(it) } ?: Dashboard.starter())
        }
        catch (_: Exception) { error="Saved data cannot be read. It has not been overwritten." }
        if(checkOnLaunch)checkUpdates()
        setContent {
            MaterialTheme(colorScheme=darkColorScheme(primary=Color(0xFF91C8FF),background=Color(0xFF0B1422),surface=Color(0xFF152437))) {
                val d=dashboard
                val rootFocus=remember{FocusRequester()}
                LaunchedEffect(Unit){rootFocus.requestFocus()}
                SideEffect{refreshMediaSession()}
                Box(Modifier.fillMaxSize().onPreviewKeyEvent{handlePhysicalEvent(it.nativeKeyEvent)}.focusRequester(rootFocus).focusable()){
                if(d==null) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding(),contentAlignment=Alignment.Center) {
                    Column(horizontalAlignment=Alignment.CenterHorizontally,modifier=Modifier.padding(24.dp)) {
                        Text(error ?: "Loading…",color=Color.White)
                        if(error!=null)OutlinedButton(onClick={importFile.launch(arrayOf("application/json","text/plain","application/octet-stream"))}){Text("Restore from backup")}
                    }
                }
                else library?.let { lib ->
                    key(lib.activeId) {
                        CounterScreen(d,editing,{editing=it},::save,error,{configuring=it},
                            {exportFile.launch("FW-Counter-profiles.json")},{importFile.launch(arrayOf("application/json","text/plain","application/octet-stream"))},
                            lib, { next -> if(saveLibrary(next)){editing=false;true}else false }, ::count, {updateOpen=true}, updateOffer!=null, learning, learnedKey, learningBubble, {id->learningBubble=id;learnedKey=null;learning=true;refreshMediaSession()}, {learning=false;learnedKey=null;learningBubble=null;refreshMediaSession()})
                    }
                }
                }
                if(updateOpen) UpdateDialog(
                    updateBusy,updateMessage,updateOffer,updateFile!=null,updateProgress,checkOnLaunch,
                    {v->if(prefs.edit().putBoolean("update-on-launch",v).commit())checkOnLaunch=v},
                    {updateOpen=false},::checkUpdates,::downloadUpdate,::installUpdate,::openInstallSettings)
                pendingRestore?.let { candidate ->
                    AlertDialog(onDismissRequest={pendingRestore=null},title={Text("Replace all dashboards?")},
                        text={Text("This replaces the entire profile library, including counts and layouts. Export a backup first if you need to retain them.")},
                        confirmButton={Button(onClick={if(saveLibrary(candidate)){pendingRestore=null;editing=false}}){Text("Restore")}},
                        dismissButton={OutlinedButton(onClick={pendingRestore=null}){Text("Cancel")}})
                }
                pendingLegacy?.let { candidate ->
                    AlertDialog(onDismissRequest={pendingLegacy=null},title={Text("Import dashboard as new profile?")},
                        text={Text("Your existing profiles and counts stay intact.")},
                        confirmButton={Button(enabled=(library?.profiles?.size?:30)<30,onClick={
                            val lib=library
                            if(lib!=null && lib.profiles.size<30 && saveLibrary(lib.add("Imported dashboard",candidate))){pendingLegacy=null;editing=false}
                        }){Text("Import")}},dismissButton={OutlinedButton(onClick={pendingLegacy=null}){Text("Cancel")}})
                }
            }
        }
    }
    private fun postUpdate(action:()->Unit){runOnUiThread{if(!isDestroyed&&!isFinishing)action()}}
    private fun checkUpdates(){
        if(updateBusy)return
        updateBusy=true;updateMessage="Checking official releases…";updateProgress=-1;updateOffer=null;updateFile=null
        updateIo.execute{
            try{
                val result=CounterUpdater.check(applicationContext)
                postUpdate{
                    updateOffer=result.offer
                    updateMessage=if(result.offer==null)"No newer eligible build found via ${result.source}." else "New release available via ${result.source}. Back up profiles before installing."
                    updateBusy=false
                }
            }catch(e:Exception){postUpdate{updateMessage="Update check failed: "+(e.message?.take(180)?:"Connection unavailable");updateBusy=false}}
        }
    }
    private fun downloadUpdate(){
        val offer=updateOffer?:return
        if(updateBusy)return
        updateBusy=true;updateProgress=0;updateFile=null;updateMessage="Downloading and verifying…"
        updateIo.execute{
            try{
                val file=CounterUpdater.obtain(applicationContext,offer){p->postUpdate{updateProgress=p}}
                postUpdate{updateFile=file;updateMessage="APK verified. Ready for Android installation.";updateBusy=false;updateProgress=-1}
            }catch(e:Exception){postUpdate{updateMessage="Download rejected or failed: "+(e.message?.take(180)?:"Unknown error");updateBusy=false;updateProgress=-1}}
        }
    }
    private fun openInstallSettings(){
        try{startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+packageName)))}
        catch(_:Exception){updateMessage="Android install settings are unavailable. Use FW Hub instead."}
    }
    private fun installUpdate(){
        val file=updateFile?:return
        val offer=updateOffer?:return
        if(updateBusy)return
        if(!packageManager.canRequestPackageInstalls()){
            updateMessage="Android requires permission to install from FW Counter. Open install settings, enable it, return and tap Install."
            return
        }
        updateBusy=true;updateMessage="Rechecking APK…"
        updateIo.execute{
            try{
                CounterUpdater.verify(applicationContext,file,offer)
                postUpdate{
                    try{
                        val uri=FileProvider.getUriForFile(this,packageName+".updates",file)
                        val intent=Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        startActivity(intent)
                        updateMessage="Follow Android’s installation confirmation. Do not uninstall your existing app."
                    }catch(_:Exception){updateMessage="Android installer unavailable. Use FW Hub instead."}
                    updateBusy=false
                }
            }catch(e:Exception){postUpdate{updateBusy=false;updateFile=null;updateMessage="APK rejected: "+(e.message?.take(180)?:"Verification failed")}}
        }
    }
    private fun save(d:Dashboard):Boolean {
        val lib=library ?: return false
        return saveLibrary(lib.update(d))
    }
    private fun saveLibrary(lib: ProfileLibrary): Boolean {
        return try {
            val encoded=json.encodeToString(lib)
            require(encoded.toByteArray(Charsets.UTF_8).size<=2_000_000)
            if(!prefs.edit().putString("profiles-v2",encoded).commit()) { error="Save failed; change not applied."; false }
            else { library=lib; error=null; true }
        } catch (_:Exception) { error="Save failed; change not applied."; false }
    }
    private fun count(d:Dashboard,actions:List<Action>,source:String):Boolean {
        val next=try{d.applyChecked(actions,source)}catch(e:RandomRuleException){error=e.message;return false}
        if(next==d || !save(next))return false
        if(d.sound && d.soundVolume>0)try {
            if(tone==null || toneVolume!=d.soundVolume){
                tone?.release();tone=null
                tone=ToneGenerator(AudioManager.STREAM_MUSIC,d.soundVolume);toneVolume=d.soundVolume
            }
            tone?.startTone(when(d.soundStyle){"Beep"->ToneGenerator.TONE_PROP_BEEP;"Chime"->ToneGenerator.TONE_PROP_ACK;else->ToneGenerator.TONE_DTMF_0},if(d.soundStyle=="Click")35 else 90)
        }catch(_:Exception){tone?.release();tone=null}
        return true
    }
    private fun physicalAvailable():Boolean =
        foreground && hasWindowFocus() && !editing && !configuring && !learning && !updateOpen &&
            pendingRestore==null && pendingLegacy==null && dashboard?.physical==true
    private fun canLearn()=foreground && learning && learningBubble!=null
    private fun handlePhysicalEvent(event:KeyEvent):Boolean{
        val code=event.keyCode
        val shortcut=event.shortcutValue()
        val key=event.deviceId to code
        if(event.action==KeyEvent.ACTION_UP)return heldKeys.remove(key)
        if(event.action!=KeyEvent.ACTION_DOWN || !PhysicalKeys.allowed(code))return false
        if(key in heldKeys)return true
        if(canLearn()){
            if(code in 57..60 || code in 113..118)return false
            heldKeys.add(key)
            if(event.repeatCount==0){learnedKey=shortcut;learning=false;refreshMediaSession()}
            return true
        }
        val d=dashboard?:return false
        if(!physicalAvailable())return false
        val actions=d.actionsForKey(shortcut)
        if(actions.isEmpty())return false
        heldKeys.add(key)
        if(event.repeatCount==0)runPhysical(d,shortcut,actions)
        return true
    }
    private fun runPhysical(d:Dashboard,code:Int,actions:List<Action>){
        if(count(d,actions,"Key: "+Shortcuts.label(code)) && d.haptics)
            window.decorView.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
    }
    private fun transportCommand(code:Int,alternate:Int?=null){
        if(canLearn()){learnedKey=code;learning=false;refreshMediaSession();return}
        val d=dashboard?:return
        if(!physicalAvailable())return
        val resolved=if(d.actionsForKey(code).isNotEmpty())code else alternate?:code
        val actions=d.actionsForKey(resolved)
        if(actions.isNotEmpty())runPhysical(d,resolved,actions)
    }
    @Suppress("DEPRECATION")
    private fun prepareMediaSession(){
        mediaSession=MediaSession(this,"FW Counter controls").apply{
            setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
            setCallback(object:MediaSession.Callback(){
                override fun onMediaButtonEvent(intent:Intent):Boolean{
                    val event=intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)?:return false
                    return handlePhysicalEvent(event)
                }
                override fun onPlay()=transportCommand(KeyEvent.KEYCODE_MEDIA_PLAY,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                override fun onPause()=transportCommand(KeyEvent.KEYCODE_MEDIA_PAUSE,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                override fun onSkipToNext()=transportCommand(KeyEvent.KEYCODE_MEDIA_NEXT)
                override fun onSkipToPrevious()=transportCommand(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                override fun onStop()=transportCommand(KeyEvent.KEYCODE_MEDIA_STOP)
                override fun onFastForward()=transportCommand(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
                override fun onRewind()=transportCommand(KeyEvent.KEYCODE_MEDIA_REWIND)
            })
        }
    }
    private fun refreshMediaSession(){
        val session=mediaSession?:return
        val d=dashboard
        val codes=if(canLearn())PhysicalKeys.mediaCodes else if(physicalAvailable() && d!=null)
            PhysicalKeys.mediaCodes.filter{d.actionsForKey(it).isNotEmpty()}.toSet() else emptySet()
        var mask=0L
        if(85 in codes || 79 in codes || 126 in codes)mask=mask or PlaybackState.ACTION_PLAY
        if(85 in codes || 79 in codes || 127 in codes)mask=mask or PlaybackState.ACTION_PAUSE
        if(85 in codes || 79 in codes)mask=mask or PlaybackState.ACTION_PLAY_PAUSE
        if(87 in codes)mask=mask or PlaybackState.ACTION_SKIP_TO_NEXT
        if(88 in codes)mask=mask or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        if(86 in codes)mask=mask or PlaybackState.ACTION_STOP
        if(89 in codes)mask=mask or PlaybackState.ACTION_REWIND
        if(90 in codes)mask=mask or PlaybackState.ACTION_FAST_FORWARD
        if(mask!=mediaMask){
            mediaMask=mask
            session.setPlaybackState(PlaybackState.Builder().setActions(mask).setState(PlaybackState.STATE_PAUSED,0L,0f).build())
        }
        if(session.isActive!=(codes.isNotEmpty()))session.isActive=codes.isNotEmpty()
    }
    override fun onResume(){super.onResume();foreground=true;refreshMediaSession()}
    override fun onPause(){foreground=false;learning=false;learnedKey=null;learningBubble=null;heldKeys.clear();refreshMediaSession();super.onPause()}
    override fun onDestroy(){mediaSession?.release();mediaSession=null;updateIo.shutdownNow();tone?.release();tone=null;super.onDestroy()}
    override fun onKeyDown(keyCode:Int,event:KeyEvent):Boolean =
        handlePhysicalEvent(event)||super.onKeyDown(keyCode,event)
    override fun onKeyUp(keyCode:Int,event:KeyEvent):Boolean =
        handlePhysicalEvent(event)||super.onKeyUp(keyCode,event)
    override fun onWindowFocusChanged(hasFocus:Boolean){
        super.onWindowFocusChanged(hasFocus)
        if(!hasFocus)heldKeys.clear()
        refreshMediaSession()
    }
}

@Composable private fun CounterScreen(d: Dashboard, edit: Boolean, setEdit:(Boolean)->Unit, save:(Dashboard)->Boolean, error:String?, setConfiguring:(Boolean)->Unit, export:()->Unit, restore:()->Unit, library:ProfileLibrary, saveProfiles:(ProfileLibrary)->Boolean, count:(Dashboard,List<Action>,String)->Boolean, openUpdates:()->Unit, updateAvailable:Boolean, learning:Boolean, learnedKey:Int?, learningBubble:String?, startLearning:(String)->Unit, stopLearning:()->Unit) {
    var menuSection by remember{mutableStateOf("Dashboard")}
    var menu by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    var add by remember { mutableStateOf(false) }
    var volume by remember { mutableStateOf(false) }
    var profiles by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(false) }
    SideEffect { setConfiguring(menu || selected!=null || add || volume || profiles || historyOpen) }
    val haptic=LocalHapticFeedback.current
    val latest by rememberUpdatedState(d)
    val latestSave by rememberUpdatedState(save)
    // One stable preview state for the lifetime of this dashboard. Placement and
    // layer modifiers read it directly during layout/draw, not from a captured pose.
    val gesturePreview=remember{mutableStateOf<BubblePose?>(null)}
    val alignmentPreview=remember{mutableStateOf<MagneticAlignment?>(null)}
    LaunchedEffect(edit){if(!edit){gesturePreview.value=null;alignmentPreview.value=null}}
    BackHandler(edit || menu || selected!=null || add || volume || profiles || historyOpen) { if(historyOpen)historyOpen=false else if(profiles) profiles=false else if(volume) volume=false else if(add) add=false else if(selected!=null) selected=null else if(menu) menu=false else setEdit(false) }
    val backdrop=when(d.theme){
        "Mustang"->listOf(Color(0xFF381C2B),Color(0xFF1B111E),Color(0xFF100D18))
        "Midnight"->listOf(Color(0xFF343B4A),Color(0xFF161B25),Color(0xFF090D14))
        else->listOf(Color(0xFF294F76),Color(0xFF162B46),Color(0xFF0B1422))
    }
    val accent=if(d.theme=="Mustang")Color(0xFFFFA7B3)else Color(0xFFB9DCFF)
    Column(Modifier.fillMaxSize().background(Brush.linearGradient(backdrop)).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=4.dp).clip(RoundedCornerShape(24.dp))
            .background(Brush.verticalGradient(listOf(Color.White.copy(alpha=.16f),Color.White.copy(alpha=.045f))))
            .border(1.dp,Color.White.copy(alpha=.17f),RoundedCornerShape(24.dp)).padding(horizontal=5.dp,vertical=2.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Image(painterResource(R.drawable.fw_counter_logo),contentDescription="FW Counter",modifier=Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)))
            OutlinedButton(onClick={profiles=true},modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=5.dp,vertical=3.dp),shape=RoundedCornerShape(16.dp)){ Column(horizontalAlignment=Alignment.Start){
                Text("FW COUNTER",color=accent,fontSize=10.sp,fontWeight=FontWeight.SemiBold,letterSpacing=1.sp,maxLines=1)
                Text(library.active.name+" ▾",color=Color.White,fontSize=12.sp,fontWeight=FontWeight.Medium,maxLines=1,overflow=TextOverflow.Ellipsis)
            }}
            GlassTool("↶","Undo",d.undo.isNotEmpty(),false){save(latest.undoLast())}
            GlassTool("↷","Redo",d.redo.isNotEmpty(),false){save(latest.redoLast())}
            GlassTool(if(edit)"✓" else "✎",if(edit)"Lock layout" else "Edit layout",true,edit){setEdit(!edit)}
            GlassTool("eye",if(d.showHidden)"Hide hidden bubbles" else "Show hidden bubbles",true,d.showHidden){save(latest.copy(showHidden=!latest.showHidden))}
            GlassTool("☰",if(updateAvailable)"Menu, update available" else "Menu",true,updateAvailable){menu=true}
        }
        if(edit) Text("EDIT · Drag · Pinch · Twist · Tap for settings",color=accent,fontSize=11.sp,modifier=Modifier.padding(horizontal=16.dp,vertical=3.dp))
        if(error!=null) Text(error,color=Color(0xFFFFA8A8),modifier=Modifier.padding(12.dp))
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal=6.dp,vertical=3.dp)) {
            val density=LocalDensity.current
            val availableW=maxWidth
            val availableH=maxHeight
            val cw=availableW.value;val ch=availableH.value
            Box(Modifier.fillMaxSize().then(if(edit && cw>=48f && ch>=48f)Modifier.pointerInput(cw,ch,edit,density.density){
                awaitEachGesture{
                    val down=awaitFirstDown(requireUnconsumed=false)
                    val px=with(density){down.position.x.toDp().value};val py=with(density){down.position.y.toDp().value}
                    val target=latest.visibleBubbles().asReversed().firstOrNull{ BubblePose.from(it,cw,ch).contains(px,py,it.circle)}
                    if(target==null)return@awaitEachGesture
                    down.consume()
                    var pose=BubblePose.from(target,cw,ch)
                    gesturePreview.value=pose
                    alignmentPreview.value=null
                    var moved=false
                    var hasTwisted=false
                    var accumulated=Offset.Zero
                    var canceled=false
                    try{
                        do{
                            val event=awaitPointerEvent()
                            if(event.changes.any{it.isConsumed}){canceled=true;break}
                            val pan=event.calculatePan()
                            val multi=event.changes.count{it.pressed}>1
                            val turn=if(multi)event.calculateRotation()else 0f
                            if(kotlin.math.abs(turn)>.01f)hasTwisted=true
                            val wasMoving=moved
                            accumulated+=pan
                            if(!moved && (multi||accumulated.getDistance()>viewConfiguration.touchSlop))moved=true
                            if(moved){
                                val appliedPan=if(!wasMoving && !multi)accumulated else pan
                                val focus=event.calculateCentroid(useCurrent=false)
                                if(focus.x.isFinite()&&focus.y.isFinite()){
                                    pose=pose.gesture(with(density){focus.x.toDp().value},with(density){focus.y.toDp().value},
                                        with(density){appliedPan.x.toDp().value},with(density){appliedPan.y.toDp().value},
                                        if(multi)event.calculateZoom()else 1f,turn,cw,ch)
                                    val settings=latest
                                    val snap=if(settings.magnets)pose.magnetize(settings.visibleBubbles().filter{it.id!=target.id}.map{BubblePose.from(it,cw,ch)},cw,ch,settings.magnetStrength.toFloat(),settings.snapAngle && hasTwisted)else MagneticAlignment(pose)
                                    alignmentPreview.value=snap
                                    gesturePreview.value=snap.pose
                                }
                            }
                            event.changes.forEach{it.consume()}
                        }while(event.changes.any{it.pressed})
                        if(!canceled){
                            if(moved){
                                val finalPose=gesturePreview.value?.takeIf{it.id==target.id}?:pose
                                val sized=finalPose.copy(width=finalPose.width.roundToInt().toFloat(),height=finalPose.height.roundToInt().toFloat()).bounded(cw,ch)
                                val rounded=if(latest.snap && !latest.magnets)sized.snapPosition(cw,ch)else sized
                                latestSave(latest.transformBubble(target.id,rounded.width.toInt(),rounded.height.toInt(),rounded.x(cw),rounded.y(ch),rounded.angle))
                            }else selected=target.id
                        }
                    }finally{gesturePreview.value=null;alignmentPreview.value=null}
                }
            }else Modifier)){
            if(edit && d.magnets){
                Canvas(Modifier.fillMaxSize().zIndex(10000f)){
                    val active=alignmentPreview.value
                    val guide=accent.copy(alpha=.60f)
                    active?.guideX?.let{x->val p=x.dp.toPx();drawLine(guide,Offset(p,0f),Offset(p,size.height),strokeWidth=1.dp.toPx())}
                    active?.guideY?.let{y->val p=y.dp.toPx();drawLine(guide,Offset(0f,p),Offset(size.width,p),strokeWidth=1.dp.toPx())}
                }
            }
            d.visibleBubbles().forEachIndexed { index,b ->
                key(b.id) {
                    val storedPose=rememberUpdatedState(BubblePose.from(b,cw,ch))
                    val bubbleId=b.id
                    val livePose=remember(bubbleId,gesturePreview,storedPose){
                        { gesturePreview.value?.takeIf{it.id==bubbleId}?:storedPose.value }
                    }
                    // Dragging only invalidates placement, while pinch remeasures
                    // only when the actual size changes. Rotation is a layer read.
                    val dimensions by remember(livePose){
                        derivedStateOf{val current=livePose();DpSize(current.width.dp,current.height.dp)}
                    }
                    val w=dimensions.width;val h=dimensions.height
                    val shape=if(b.circle) CircleShape else RoundedCornerShape((minOf(w.value,h.value)*.32f).coerceIn(16f,36f).dp)
                    val base=Color(b.color.toInt())
                    val ink=Color(b.textColor.toInt())
                    val interaction=remember{MutableInteractionSource()}
                    val dentDepth=remember{Animatable(0f)}
                    var contact by remember{mutableStateOf(Offset.Unspecified)}
                    LaunchedEffect(interaction,edit,d.squish,d.glass){
                        dentDepth.snapTo(0f)
                        contact=Offset.Unspecified
                        if(!edit && d.squish && d.glass){
                            var active:PressInteraction.Press?=null
                            var motion:Job?=null
                            interaction.interactions.collect{event->
                                when(event){
                                    is PressInteraction.Press->{
                                        active=event
                                        contact=event.pressPosition
                                        motion?.cancel()
                                        motion=launch{dentDepth.animateTo(1f,spring(dampingRatio=.87f,stiffness=1100f))}
                                    }
                                    is PressInteraction.Release->if(event.press==active){
                                        active=null
                                        motion?.cancel()
                                        motion=launch{
                                            // Give a quick tap a visible indentation before the rebound.
                                            if(dentDepth.value<.40f)dentDepth.animateTo(.68f,spring(dampingRatio=.95f,stiffness=1800f))
                                            dentDepth.animateTo(0f,spring(dampingRatio=.52f,stiffness=380f))
                                            contact=Offset.Unspecified
                                        }
                                    }
                                    is PressInteraction.Cancel->if(event.press==active){
                                        active=null
                                        motion?.cancel()
                                        motion=launch{
                                            dentDepth.animateTo(0f,spring(dampingRatio=.75f,stiffness=650f))
                                            contact=Offset.Unspecified
                                        }
                                    }
                                }
                            }
                        }
                    }
                    val content=when(b.kind) { Kind.COUNTER -> d.counters.find{it.id==b.counterId}?.value?.toString() ?: "—"; else -> b.label }
                    val action: () -> Unit = {
                        val current=latest
                        if(edit) selected=b.id else when(b.kind) {
                            Kind.MENU -> menu=true
                            Kind.COUNTER -> selected=b.id
                            Kind.BUTTON -> { if(count(current,b.actions,b.label.ifBlank{"Button"}) && current.haptics) haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                        }
                    }
                    Box(Modifier.zIndex(index.toFloat())
                        .offset {
                            val current=livePose()
                            IntOffset((current.cx-current.width/2f).dp.roundToPx(),(current.cy-current.height/2f).dp.roundToPx())
                        }.size(w,h)
                        .graphicsLayer{rotationZ=livePose().angle}
                        .then(if(!edit)Modifier.clickable(interactionSource=interaction,indication=null,onClick=action)else Modifier)
                        .then(if(d.glass)Modifier.soapFilm(base,b.opacity,b.circle,edit,{contact},{dentDepth.value},b.borderWidth) else Modifier
                            .shadow(if(edit)2.dp else 4.dp,shape,clip=false)
                            .clip(shape).background(base.copy(alpha=b.opacity))
                            .then(if(edit || b.borderWidth>0f)Modifier.border(if(edit)1.dp else b.borderWidth.dp,Color.White.copy(alpha=if(edit).8f else .15f*b.opacity),shape)else Modifier))
                        ,contentAlignment=Alignment.Center) {
                        Column(horizontalAlignment=Alignment.CenterHorizontally,modifier=Modifier.padding(4.dp)) {
                            if(b.hidden)Text("Hidden",fontSize=9.sp,color=ink.copy(alpha=.72f),maxLines=1)
                            if(b.kind==Kind.COUNTER) Text(d.counters.find{it.id==b.counterId}?.name ?: "",color=ink,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                            Text(content,color=ink,fontSize=b.textSize.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis,style=LocalTextStyle.current.copy(shadow=androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha=.45f),androidx.compose.ui.geometry.Offset(0f,1f),3f)))
                        }
                    }
                }
            }
            }
        }
    }
    if(menu) AlertDialog(onDismissRequest={menu=false},title={Text("Control panel")},text={
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            MenuTabs(listOf("Dashboard","Appearance","Controls","Data"),menuSection,{menuSection=it})
            key(menuSection){Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            when(menuSection){
            "Dashboard"->{
            MenuHeading("Manage dashboard")
            OutlinedButton(modifier=Modifier.fillMaxWidth(),onClick={menu=false;profiles=true}){Text("Dashboard profiles")}
            OutlinedButton(modifier=Modifier.fillMaxWidth(),onClick={setEdit(!edit);menu=false}) {Text(if(edit)"Lock layout" else "Edit layout")}
            Button(modifier=Modifier.fillMaxWidth(),onClick={menu=false;add=true}) {Text("Add counter")}
            OutlinedButton(modifier=Modifier.fillMaxWidth(),onClick={if(save(latest.addRandomGenerator())){menu=false;setEdit(true)}}){Text("Add random number generator")}
            Text("Creates a result display and a Roll button. Edit its random range in Actions.",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            val hidden=latest.counters.filter{c->latest.bubbles.none{it.kind==Kind.COUNTER && it.counterId==c.id}}
            hidden.forEach{c->OutlinedButton(modifier=Modifier.fillMaxWidth(),onClick={
                if(save(latest.copy(bubbles=latest.bubbles+Bubble(kind=Kind.COUNTER,counterId=c.id,x=.5f,y=.2f,width=180,height=100,color=0xFF1D3049)))){menu=false;setEdit(true)}
            }){Text("Restore display: "+c.name)}}
            Button(modifier=Modifier.fillMaxWidth(),onClick={
                val c=latest.counters.firstOrNull()
                if(c!=null && save(latest.copy(bubbles=latest.bubbles+Bubble(kind=Kind.BUTTON,label="+",actions=listOf(Action(c.id)),x=.7f,y=.45f)))){menu=false;setEdit(true)}
            },enabled=d.counters.isNotEmpty()) {Text("Add button")}
            MenuHeading("Layout alignment")
            Row(verticalAlignment=Alignment.CenterVertically){Text("Magnetic alignment",Modifier.weight(1f));Switch(d.magnets,{save(latest.copy(magnets=it))})}
            if(d.magnets){
                Text("Snap nearby edges and centres; drag away to release.",fontSize=12.sp)
                var strength by remember(d.magnetStrength){mutableFloatStateOf(d.magnetStrength.toFloat())}
                Text("Magnet range")
                Slider(strength,{strength=it},onValueChangeFinished={save(latest.copy(magnetStrength=strength.roundToInt()))},valueRange=3f..20f)
                Row(verticalAlignment=Alignment.CenterVertically){Text("Snap rotation near 15°",Modifier.weight(1f));Switch(d.snapAngle,{save(latest.copy(snapAngle=it))})}
            }else Row(verticalAlignment=Alignment.CenterVertically){Text("Snap to position grid",Modifier.weight(1f));Switch(d.snap,{save(latest.copy(snap=it))})}
            }
            "Appearance"->{
            MenuHeading("Dashboard theme")
            Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){listOf("Falcon","Mustang","Midnight").forEach{theme->FilterChip(d.theme==theme,{save(latest.copy(theme=theme))},{Text(theme,fontSize=11.sp)},modifier=Modifier.weight(1f))}}
            Row(verticalAlignment=Alignment.CenterVertically){Text("Soap-film bubbles",Modifier.weight(1f));Switch(d.glass,{save(latest.copy(glass=it))})}
            Row(verticalAlignment=Alignment.CenterVertically){Text("Fingertip membrane dent",Modifier.weight(1f));Switch(d.squish,{save(latest.copy(squish=it))})}
            }
            "Controls"->{
                MenuHeading("Physical controls")
                Row(verticalAlignment=Alignment.CenterVertically){Text("Enable remote and keyboard",Modifier.weight(1f));Switch(d.physical,{save(latest.copy(physical=it))})}
                Text("Assign shortcuts in each action bubble. Controls work while locked.",fontSize=12.sp)
                OutlinedButton(onClick={menu=false;volume=true},modifier=Modifier.fillMaxWidth()){Text("Legacy volume actions")}
                HorizontalDivider()
                MenuHeading("Feedback")
                Row(verticalAlignment=Alignment.CenterVertically){Text("Haptics",Modifier.weight(1f));Switch(d.haptics,{save(latest.copy(haptics=it))})}
                Row(verticalAlignment=Alignment.CenterVertically){Text("Sound feedback",Modifier.weight(1f));Switch(d.sound,{save(latest.copy(sound=it))})}
                if(d.sound){
                    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){listOf("Click","Beep","Chime").forEach{style->FilterChip(d.soundStyle==style,{save(latest.copy(soundStyle=style))},{Text(style,fontSize=11.sp)},modifier=Modifier.weight(1f))}}
                    Text("Sound volume")
                    var loudness by remember(d.soundVolume){mutableFloatStateOf(d.soundVolume.toFloat())}
                    Slider(loudness,{loudness=it},onValueChangeFinished={save(latest.copy(soundVolume=loudness.toInt()))},valueRange=0f..100f)
                }
            }
            else->{
                MenuHeading("History & backups")
                OutlinedButton(onClick={menu=false;historyOpen=true},modifier=Modifier.fillMaxWidth()){Text("Counting history")}
                OutlinedButton(onClick={menu=false;export()},modifier=Modifier.fillMaxWidth()){Text("Export all profiles")}
                OutlinedButton(onClick={menu=false;restore()},modifier=Modifier.fillMaxWidth()){Text("Import / restore backup")}
                HorizontalDivider()
                MenuHeading("Software")
                Button(onClick={menu=false;openUpdates()},modifier=Modifier.fillMaxWidth()){Text(if(updateAvailable)"Update available" else "Check for updates")}
                Text(BuildConfig.VERSION_NAME+" · build "+BuildConfig.VERSION_CODE,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            }
            }}
        }
    },confirmButton={Button(onClick={menu=false}){Text("Close")}})
    if(add) {
        var name by remember {mutableStateOf("")}
        AlertDialog(onDismissRequest={add=false},title={Text("New counter")},text={OutlinedTextField(name,{name=it},label={Text("Name")},singleLine=true)},
            confirmButton={Button(enabled=name.isNotBlank(),onClick={if(save(latest.addCounter(name.trim().take(80)))){add=false;setEdit(true)}}){Text("Add")}},
            dismissButton={OutlinedButton(onClick={add=false}){Text("Cancel")}})
    }
    if(historyOpen) HistoryDialog(d,{historyOpen=false},{save(latest.copy(history=emptyList()))})
    if(profiles) ProfilesDialog(library,{profiles=false},{next->if(saveProfiles(next))profiles=false})
    if(volume) VolumeDialog(d,{volume=false},{next->if(save(next))volume=false})
    val b=d.bubbles.find{it.id==selected}
    if(b!=null) BubbleDialog(d,b,edit,{stopLearning();selected=null},{next->if(save(next)){stopLearning();selected=null}},learning && learningBubble==b.id,learnedKey.takeIf{learningBubble==b.id},{startLearning(b.id)},stopLearning)
}

private data class DraftAction(val id:String=newId(),val target:String,val op:Operation=Operation.ADD,val amount:String="1",val step:Boolean=false,
    val randomMin:String="1",val randomMax:String="100",val relation:RandomRelation=RandomRelation.INDEPENDENT,
    val referenceId:String?=null,val distance:String="0") {
    fun valid(counters:List<Counter>):Boolean {
        val c=counters.firstOrNull{it.id==target}?:return false
        if(op==Operation.RANDOM){
            val low=randomMin.toLongOrNull()?:return false
            val high=randomMax.toLongOrNull()?:return false
            return low<=high && maxOf(low,c.minimum?:Long.MIN_VALUE)<=minOf(high,c.maximum?:Long.MAX_VALUE) &&
                (relation==RandomRelation.INDEPENDENT || (referenceId!=target && counters.any{it.id==referenceId} && (!relation.distance || (distance.toLongOrNull()?:-1)>=0)))
        }
        return op==Operation.RESET || (op==Operation.ADD && step) || amount.toLongOrNull()!=null
    }
    fun action()=Action(target,op,when {
        op==Operation.RESET || op==Operation.RANDOM -> 0
        op==Operation.ADD && step -> if(amount.startsWith("-"))-1 else 1
        else -> amount.toLong()
    },op==Operation.ADD && step,if(op==Operation.RANDOM)randomMin.toLong()else 1,if(op==Operation.RANDOM)randomMax.toLong()else 100,
        if(op==Operation.RANDOM)relation else RandomRelation.INDEPENDENT,
        if(op==Operation.RANDOM && relation!=RandomRelation.INDEPENDENT)referenceId else null,
        if(op==Operation.RANDOM && relation.distance)distance.toLong()else 0)
}
private fun List<DraftAction>.validGroup(counters:List<Counter>)=all{it.valid(counters)} && randomRulesError(counters,map{it.action()})==null
private fun List<Action>.drafts()=map{DraftAction(target=it.counterId,op=it.operation,amount=it.amount.toString(),step=it.useStep,randomMin=it.randomMin.toString(),randomMax=it.randomMax.toString(),relation=it.relation,referenceId=it.referenceId,distance=it.distance.toString())}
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
                        OutlinedButton(onClick={change(actions.filterNot{it.id==a.id})}){Text("Remove")}
                    }
                    Box {
                        OutlinedButton(onClick={expanded=true},modifier=Modifier.fillMaxWidth()){Text(counters.find{it.id==a.target}?.name?:"Select counter")}
                        DropdownMenu(expanded,{expanded=false}){counters.forEach{c->DropdownMenuItem(text={Text(c.name)},onClick={update(a.copy(target=c.id));expanded=false})}}
                    }
                    Operation.entries.chunked(2).forEach{row->
                        Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){row.forEach{op->
                            FilterChip(a.op==op,{update(a.copy(op=op))},{Text(when(op){Operation.ADD->"Add";Operation.SET->"Set";Operation.RESET->"Reset";Operation.RANDOM->"Random"},fontSize=12.sp)},modifier=Modifier.weight(1f))
                        }}
                    }
                    if(a.op==Operation.ADD){
                        Row(verticalAlignment=Alignment.CenterVertically){Text("Use counter step",Modifier.weight(1f));Switch(a.step,{update(a.copy(step=it,amount=if(it && a.amount.startsWith("-"))"-1" else if(it)"1" else a.amount))})}
                    }
                    if(a.op==Operation.RANDOM){
                        OutlinedTextField(a.randomMin,{update(a.copy(randomMin=it.take(20)))},label={Text("Random minimum")},singleLine=true,isError=a.randomMin.toLongOrNull()==null)
                        OutlinedTextField(a.randomMax,{update(a.copy(randomMax=it.take(20)))},label={Text("Random maximum")},singleLine=true,isError=a.randomMax.toLongOrNull()==null)
                        Text("Both endpoints are included. Replaces the target value with a random whole number. Existing counter limits still apply.",fontSize=12.sp)
                        var ruleMenu by remember{mutableStateOf(false)}
                        var refMenu by remember{mutableStateOf(false)}
                        val alternatives=counters.filter{it.id!=a.target}
                        MenuHeading("Relationship")
                        Box{
                            OutlinedButton(onClick={ruleMenu=true},modifier=Modifier.fillMaxWidth()){Text(a.relation.title)}
                            DropdownMenu(ruleMenu,{ruleMenu=false}){
                                RandomRelation.entries.forEach{rule->DropdownMenuItem(text={Text(rule.title)},onClick={
                                    update(a.copy(relation=rule,referenceId=if(rule==RandomRelation.INDEPENDENT)null else a.referenceId?.takeIf{it!=a.target}?:alternatives.firstOrNull()?.id))
                                    ruleMenu=false
                                },enabled=rule==RandomRelation.INDEPENDENT || alternatives.isNotEmpty())}
                            }
                        }
                        if(a.relation!=RandomRelation.INDEPENDENT){
                            Box{
                                OutlinedButton(onClick={refMenu=true},modifier=Modifier.fillMaxWidth()){Text(counters.firstOrNull{it.id==a.referenceId}?.name?:"Select comparison counter")}
                                DropdownMenu(refMenu,{refMenu=false}){alternatives.forEach{c->DropdownMenuItem(text={Text(c.name)},onClick={update(a.copy(referenceId=c.id));refMenu=false})}}
                            }
                            if(a.relation.distance)OutlinedTextField(a.distance,{update(a.copy(distance=it.take(20)))},label={Text("Distance (non-negative)")},singleLine=true,isError=(a.distance.toLongOrNull()?:-1)<0)
                            Text("Keep linked random actions together. Their ranges are solved jointly, even if the comparison roll is listed later.",fontSize=12.sp)
                        }
                        if(!a.valid(counters))Text("Check the range, comparison counter and distance.",color=MaterialTheme.colorScheme.error,fontSize=12.sp)
                    }else if(a.op==Operation.ADD && a.step){
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){FilterChip(!a.amount.startsWith("-"),{update(a.copy(amount="1"))},{Text("Increment")});FilterChip(a.amount.startsWith("-"),{update(a.copy(amount="-1"))},{Text("Decrement")})}
                    }else if(a.op!=Operation.RESET) OutlinedTextField(a.amount,{update(a.copy(amount=it.take(20)))},label={Text(if(a.op==Operation.ADD)"Signed amount" else "Set value")},singleLine=true,isError=a.amount.toLongOrNull()==null)
                    if(actions.size>1)Row{
                        OutlinedButton(enabled=index>0,onClick={val n=actions.toMutableList();val old=n.removeAt(index);n.add(index-1,old);change(n)}){Text("Earlier")}
                        OutlinedButton(enabled=index<actions.lastIndex,onClick={val n=actions.toMutableList();val old=n.removeAt(index);n.add(index+1,old);change(n)}){Text("Later")}
                    }
                }
            }
        }
    }
    if(actions.all{it.valid(counters)})randomRulesError(counters,actions.map{it.action()})?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=12.sp)}
    Button(modifier=Modifier.fillMaxWidth(),enabled=counters.isNotEmpty() && actions.size<32,onClick={change(actions+DraftAction(target=counters.first().id))}){Text("+ Add action")}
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
    },confirmButton={Button(enabled=up.validGroup(d.counters) && down.validGroup(d.counters),onClick={save(d.copy(physical=enabled,volumeUp=up.map{it.action()},volumeDown=down.map{it.action()}))}){Text("Save")}},dismissButton={OutlinedButton(onClick=close){Text("Cancel")}})
}

@Composable private fun BubbleDialog(d:Dashboard,b:Bubble,edit:Boolean,close:()->Unit,save:(Dashboard)->Unit,learning:Boolean,learnedKey:Int?,learn:()->Unit,stopLearning:()->Unit) {
    val c=d.counters.find{it.id==b.counterId}
    var name by remember(b.id){mutableStateOf(c?.name ?: b.label)}
    var value by remember(b.id){mutableStateOf(c?.value?.toString() ?: "")}
    var start by remember(b.id){mutableStateOf(c?.start?.toString() ?: "")}
    var step by remember(b.id){mutableStateOf(c?.step?.toString() ?: "1")}
    var minimum by remember(b.id){mutableStateOf(c?.minimum?.toString() ?: "")}
    var maximum by remember(b.id){mutableStateOf(c?.maximum?.toString() ?: "")}

    var opacity by remember(b.id){mutableFloatStateOf(b.opacity)}
    var textSize by remember(b.id){mutableFloatStateOf(b.textSize.toFloat())}
    var circle by remember(b.id){mutableStateOf(b.circle)}
    var colorHex by remember(b.id){mutableStateOf(rgbHex(b.color))}
    var textHex by remember(b.id){mutableStateOf(rgbHex(b.textColor))}
    var borderWidth by remember(b.id){mutableFloatStateOf(b.borderWidth)}
    val color=parseRgb(colorHex)?:b.color
    val textColor=parseRgb(textHex)?:b.textColor
    var actions by remember(b.id){mutableStateOf(b.actions.drafts())}
    var hidden by remember(b.id){mutableStateOf(b.hidden)}
    var rotation by remember(b.id){mutableFloatStateOf(b.rotation)}
    var section by remember(b.id){mutableStateOf("Actions")}
    var shortcutText by remember(b.id){mutableStateOf(d.keyAssignments.filterValues{it==b.id}.keys.sorted().joinToString(", "){Shortcuts.label(it)})}
    var physical by remember(b.id){mutableStateOf(d.physical)}
    var replaceConflicts by remember(b.id,shortcutText){mutableStateOf(false)}
    val parsed=remember(shortcutText){Shortcuts.parseList(shortcutText)}
    val conflicts=parsed.values.filter{d.keyAssignments[it]!=null && d.keyAssignments[it]!=b.id}
    val tooMany=(d.keyAssignments.filterValues{it!=b.id}+parsed.values.associateWith{b.id}).size>128
    val shortcutsValid=parsed.errors.isEmpty() && !tooMany && (conflicts.isEmpty() || replaceConflicts)
    LaunchedEffect(learnedKey){if(learnedKey!=null){shortcutText=Shortcuts.append(shortcutText,learnedKey);stopLearning()}}
    DisposableEffect(b.id){onDispose{stopLearning()}}
    var remove by remember{mutableStateOf(false)}
    var removeCounter by remember{mutableStateOf(false)}
    val min=minimum.toLongOrNull();val max=maximum.toLongOrNull()
    val validBounds=(minimum.isBlank()||min!=null)&&(maximum.isBlank()||max!=null)&&(min==null||max==null||min<=max)
    val valid=(!edit || (parseRgb(colorHex)!=null && parseRgb(textHex)!=null)) && when(b.kind){Kind.COUNTER->name.isNotBlank() && value.toLongOrNull()!=null && (!edit || (start.toLongOrNull()!=null && (step.toLongOrNull()?:0)>0 && validBounds)); Kind.BUTTON->actions.validGroup(d.counters) && shortcutsValid; Kind.MENU->true}
    AlertDialog(onDismissRequest=close,title={Text(if(edit)if(b.kind==Kind.BUTTON)"Configure button" else "Configure counter" else "Counter value")},text={
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
        if(edit)MenuTabs(if(b.kind==Kind.BUTTON)listOf("Actions","Keys","Appearance","Layout")else listOf("Actions","Appearance","Layout"),section,{if(it!="Keys")stopLearning();section=it})
        if(edit && !valid){
            val problem=when{
                parseRgb(colorHex)==null || parseRgb(textHex)==null->"Check colour values in Appearance."
                b.kind==Kind.BUTTON && !shortcutsValid->"Check shortcut assignments in Keys."
                else->"Check values and actions in Actions."
            }
            Text(problem,color=MaterialTheme.colorScheme.error,fontSize=12.sp)
        }
        key(section){Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            if(b.kind==Kind.COUNTER && (!edit || section=="Actions")){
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
                OutlinedButton(modifier=Modifier.fillMaxWidth(),onClick={value=start}){Text("Reset to starting value")}
            }
            if(edit && b.kind==Kind.BUTTON && section=="Actions"){
                OutlinedTextField(name,{name=it.take(32)},label={Text("Label")},singleLine=true)
                Text("Actions execute in order and undo together.",fontSize=12.sp)
                ActionEditor(d.counters,actions,{actions=it})
            }
            if(edit && b.kind==Kind.BUTTON && section=="Keys"){
                MenuHeading("Controller & keyboard")
                Row(verticalAlignment=Alignment.CenterVertically){Text("Enable physical controls for this dashboard",Modifier.weight(1f));Switch(physical,{physical=it})}
                Text("Type shortcuts or select remote buttons. Modifier combinations are matched exactly.",fontSize=12.sp)
                PhysicalKeys.quickCodes.chunked(2).forEach{row->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                        row.forEach{code->FilterChip(code in parsed.values,{shortcutText=if(code in parsed.values)Shortcuts.remove(shortcutText,code)else Shortcuts.append(shortcutText,code)},{Text(PhysicalKeys.label(code),fontSize=11.sp)},modifier=Modifier.weight(1f))}
                        if(row.size==1)Spacer(Modifier.weight(1f))
                    }
                }
                val captureFocus=remember{FocusRequester()}
                val keyboard=androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
                OutlinedTextField(shortcutText,{shortcutText=it.take(2000).replace("\n",", ")},modifier=Modifier.fillMaxWidth(),label={Text("Keyboard / controller shortcuts")},placeholder={Text("A, Shift-A, Ctrl-B")},isError=parsed.errors.isNotEmpty(),minLines=2,maxLines=4)
                Box(Modifier.fillMaxWidth().onPreviewKeyEvent{event->
                    val e=event.nativeKeyEvent
                    if(!learning)false else if(e.action==KeyEvent.ACTION_DOWN && e.repeatCount==0){
                        if(PhysicalKeys.allowed(e.keyCode) && e.keyCode !in 57..60 && e.keyCode !in 113..118){
                            shortcutText=Shortcuts.append(shortcutText,e.shortcutValue());stopLearning();true
                        }else false
                    }else PhysicalKeys.allowed(e.keyCode)
                }.focusRequester(captureFocus).focusable()){
                    OutlinedButton(onClick={if(learning)stopLearning()else{keyboard?.hide();learn();captureFocus.requestFocus()}},modifier=Modifier.fillMaxWidth()){Text(if(learning)"Listening… press a key (tap to cancel)" else "Learn a key")}
                }
                OutlinedButton(modifier=Modifier.fillMaxWidth(),onClick={shortcutText=parsed.values.joinToString(", "){Shortcuts.label(it)}},enabled=parsed.errors.isEmpty()){Text("Format shortcuts")}
                if(parsed.errors.isNotEmpty())Text("Unrecognized: "+parsed.errors.joinToString(", "),color=MaterialTheme.colorScheme.error,fontSize=12.sp)
                if(tooMany)Text("Dashboard shortcut limit reached.",color=MaterialTheme.colorScheme.error,fontSize=12.sp)
                if(conflicts.isNotEmpty())Row(verticalAlignment=Alignment.CenterVertically){Checkbox(replaceConflicts,{replaceConflicts=it});Text("Replace existing assignments for "+conflicts.joinToString(", "){Shortcuts.label(it)},fontSize=12.sp)}
                Text("Assigned keys run this bubble's actions while the dashboard is locked. Media keys depend on Android routing.",fontSize=12.sp)
            }
            if(edit && section=="Layout"){
                MenuHeading("Visibility & placement")
                Row(verticalAlignment=Alignment.CenterVertically){Checkbox(hidden,{hidden=it});Column(Modifier.weight(1f)){Text("Hide bubble");Text("Still works while hidden. Reveal using the eye in the top bar.",fontSize=12.sp)}}
                Text("Resize and rotate directly on the canvas with two fingers.",fontSize=12.sp)
                OutlinedButton(modifier=Modifier.fillMaxWidth(),enabled=rotation!=0f,onClick={rotation=0f}){Text(if(rotation==0f)"Rotation is reset" else "Reset rotation")}
            }
            if(edit && section=="Appearance"){
                Text("Opacity");Slider(opacity,{opacity=it},valueRange=.2f..1f)
                Text("Text size");Slider(textSize,{textSize=it},valueRange=12f..72f)
                Row(verticalAlignment=Alignment.CenterVertically){Text("Circular shape",Modifier.weight(1f));Switch(circle,{circle=it})}
                Text("Appearance",fontWeight=FontWeight.Bold)
                Box(Modifier.fillMaxWidth().height(92.dp).background(Color(0xFF172B46),RoundedCornerShape(12.dp)),contentAlignment=Alignment.Center){
                    Box(Modifier.size(140.dp,76.dp).then(if(d.glass)Modifier.soapFilm(Color(color.toInt()),opacity,circle,false,{Offset.Unspecified},{0f},borderWidth)
                        else Modifier.clip(if(circle)CircleShape else RoundedCornerShape(22.dp)).background(Color(color.toInt()).copy(alpha=opacity))),contentAlignment=Alignment.Center){
                        Text(if(b.kind==Kind.COUNTER)value.ifBlank{"0"}else name.ifBlank{"+"},color=Color(textColor.toInt()),fontSize=textSize.coerceIn(12f,38f).sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                }
                BubbleColorEditor("Bubble tint",colorHex,{colorHex=it},listOf(0xFF175CA7,0xFFAD303C,0xFF1D3049,0xFF247B58,0xFF8150B8,0xFF121212))
                BubbleColorEditor("Text colour",textHex,{textHex=it},listOf(0xFFFFFFFF,0xFFB9DCFF,0xFFFFB3CE,0xFF9DF1D1,0xFFFFE4A6,0xFF131B26))
                Text("Film border thickness · "+String.format(java.util.Locale.ROOT,"%.1f",borderWidth))
                Slider(borderWidth,{borderWidth=it},valueRange=0f..4f)
                Text("Zero hides the border; curved reflections remain.",fontSize=12.sp)
            }
            if(edit && section=="Layout"){
                HorizontalDivider()
                MenuHeading("Layer & duplicate")
                Text("These actions apply immediately and close the editor. Save other edits first.",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    OutlinedButton(modifier=Modifier.weight(1f),onClick={save(d.layer(b.id,true))}){Text("To front")}
                    OutlinedButton(modifier=Modifier.weight(1f),onClick={save(d.layer(b.id,false))}){Text("To back")}
                }
                OutlinedButton(modifier=Modifier.fillMaxWidth(),onClick={save(d.duplicateBubble(b.id))}){Text("Duplicate bubble")}
                HorizontalDivider()
                MenuHeading("Remove")
                OutlinedButton(modifier=Modifier.fillMaxWidth(),onClick={remove=true}){Text("Remove bubble",color=MaterialTheme.colorScheme.error)}
                if(c!=null)OutlinedButton(modifier=Modifier.fillMaxWidth(),onClick={removeCounter=true}){Text("Delete counter and assignments",color=MaterialTheme.colorScheme.error)}
            }
        }}}
    },confirmButton={Button(enabled=valid,onClick={
        var next=d
        if(c!=null) {
            if(edit){
                fun clamp(n:Long)=n.coerceAtLeast(min?:Long.MIN_VALUE).coerceAtMost(max?:Long.MAX_VALUE)
                val configured=c.copy(name=name.trim(),start=clamp(start.toLong()),step=step.toLong(),minimum=min,maximum=max,value=clamp(value.toLong()))
                next=d.recordValues(d.counters.map{if(it.id==c.id)configured else it},"Manual edit")
            } else next=d.apply(listOf(Action(c.id,Operation.SET,value.toLong())),"Manual edit")
        }
        if(edit) next=next.copy(bubbles=next.bubbles.map{if(it.id!=b.id)it else it.copy(opacity=opacity,textSize=textSize.toInt(),circle=circle,color=color,textColor=textColor,borderWidth=borderWidth,hidden=hidden,rotation=rotation,label=if(b.kind==Kind.BUTTON)name else b.label,actions=if(b.kind==Kind.BUTTON)actions.map{it.action()}else b.actions)})
        if(edit && b.kind==Kind.BUTTON)next=next.setBubbleKeys(b.id,parsed.values).copy(physical=physical)
        save(next)
    }){Text("Save")}},dismissButton={OutlinedButton(onClick=close){Text("Cancel")}})
    if(remove || removeCounter)AlertDialog(onDismissRequest={remove=false;removeCounter=false},title={Text(if(removeCounter)"Delete counter?" else "Remove bubble?")},text={Text(if(removeCounter)"This removes the counter and all its assigned actions." else "The counter and its value are retained when removing only its display bubble.")},confirmButton={Button(colors=ButtonDefaults.buttonColors(containerColor=MaterialTheme.colorScheme.error,contentColor=MaterialTheme.colorScheme.onError),onClick={save(if(removeCounter && c!=null)d.deleteCounter(c.id)else d.removeBubble(b.id))}){Text("Remove")}},dismissButton={OutlinedButton(onClick={remove=false;removeCounter=false}){Text("Cancel")}})
}

@Composable private fun ProfilesDialog(library:ProfileLibrary,close:()->Unit,save:(ProfileLibrary)->Unit){
    var mode by remember{mutableStateOf("")}
    var name by remember{mutableStateOf("")}
    var target by remember{mutableStateOf(library.activeId)}
    var preset by remember{mutableStateOf(Preset.TALLY)}
    val selected=library.profiles.firstOrNull{it.id==target}?:library.active
    AlertDialog(onDismissRequest=close,title={Text("Dashboard profiles")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text("Each dashboard keeps its own counts, layout, undo and settings. Export all profiles before downgrading or uninstalling.",fontSize=12.sp)
            library.profiles.forEach{p->
                Row(verticalAlignment=Alignment.CenterVertically){
                    RadioButton(p.id==target,{target=p.id;mode=""})
                    OutlinedButton(onClick={target=p.id;mode=""},modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=10.dp,vertical=8.dp)){Column(Modifier.fillMaxWidth()){
                        Text(p.name,fontWeight=FontWeight.SemiBold)
                        Text(if(p.id==library.activeId)"Active · ${p.dashboard.counters.size} counters" else "${p.dashboard.counters.size} counters",fontSize=12.sp)
                    }}
                }
            }
            HorizontalDivider()
            Button(modifier=Modifier.fillMaxWidth(),enabled=library.profiles.size<30,onClick={mode="new";name=""}){Text("New profile")}
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                OutlinedButton(modifier=Modifier.weight(1f),enabled=library.profiles.size<30,onClick={mode="copy";name=(selected.name+" copy").take(80)}){Text("Duplicate")}
                OutlinedButton(modifier=Modifier.weight(1f),onClick={mode="rename";name=selected.name}){Text("Rename")}
            }
            if(mode in listOf("new","copy","rename")){
                OutlinedTextField(name,{name=it.take(80)},label={Text("Profile name")},singleLine=true)
                if(mode=="new")Preset.entries.forEach{p->OutlinedButton(onClick={preset=p},modifier=Modifier.fillMaxWidth()){Column(Modifier.fillMaxWidth()){Text((if(preset==p)"✓ " else "")+p.title,fontWeight=FontWeight.SemiBold);Text(p.description,fontSize=12.sp)}}}
                if(mode=="copy")Text("Duplicates current values, layout and settings; clears counting history and undo/redo.",fontSize=12.sp)
                Button(modifier=Modifier.fillMaxWidth(),enabled=name.isNotBlank(),onClick={
                    save(when(mode){
                        "new"->library.add(name,preset.create())
                        "copy"->library.add(name,selected.dashboard.copy(undo=emptyList(),redo=emptyList(),history=emptyList()))
                        else->library.rename(selected.id,name)
                    })
                }){Text(if(mode=="rename")"Save name" else "Create profile")}
                OutlinedButton(modifier=Modifier.fillMaxWidth(),onClick={mode=""}){Text("Cancel changes")}
            }
            if(mode=="delete"){
                Text("Permanently delete ${selected.name} and its counts? Export a backup first.",color=MaterialTheme.colorScheme.error)
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){Button(modifier=Modifier.weight(1f),colors=ButtonDefaults.buttonColors(containerColor=MaterialTheme.colorScheme.error,contentColor=MaterialTheme.colorScheme.onError),onClick={save(library.remove(selected.id))}){Text("Delete")};OutlinedButton(modifier=Modifier.weight(1f),onClick={mode=""}){Text("Cancel")}}
            }else OutlinedButton(modifier=Modifier.fillMaxWidth(),enabled=library.profiles.size>1,onClick={mode="delete"}){Text("Delete selected profile",color=MaterialTheme.colorScheme.error)}
        }
    },confirmButton={Button(enabled=mode.isEmpty(),onClick={save(library.select(target))}){Text("Open selected")}},dismissButton={OutlinedButton(onClick=close){Text("Close")}})
}

@Composable private fun UpdateDialog(busy:Boolean,message:String,offer:UpdateOffer?,ready:Boolean,progress:Int,auto:Boolean,setAuto:(Boolean)->Unit,close:()->Unit,check:()->Unit,download:()->Unit,install:()->Unit,settings:()->Unit){
    AlertDialog(onDismissRequest={if(!busy)close()},title={Text("FW Counter updates")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            Text("Installed: "+BuildConfig.VERSION_NAME+" · build "+BuildConfig.VERSION_CODE)
            Row(verticalAlignment=Alignment.CenterVertically){Text("Check on app launch",Modifier.weight(1f));Switch(auto,{setAuto(it)})}
            Text("Internet is used only for update checks and downloads. Counting stays offline.",fontSize=12.sp)
            Text(message)
            if(offer!=null){
                Text(offer.version+" · build "+offer.code,fontWeight=FontWeight.Bold)
                Text(String.format(java.util.Locale.ROOT,"%.1f MB",offer.size/1_000_000.0))
            }
            if(busy){if(progress>=0)LinearProgressIndicator(progress={progress/100f},modifier=Modifier.fillMaxWidth())else LinearProgressIndicator(Modifier.fillMaxWidth())}
            if(ready)OutlinedButton(modifier=Modifier.fillMaxWidth(),enabled=!busy,onClick=settings){Text("Android install permission settings")}
            if(offer!=null && !busy)OutlinedButton(modifier=Modifier.fillMaxWidth(),onClick=check){Text("Check again")}
            Text("Updates require Android confirmation. Existing profiles stay in place during an ordinary upgrade.",fontSize=12.sp)
        }
    },confirmButton={Button(enabled=!busy,onClick={if(ready)install()else if(offer!=null)download()else check()}){Text(if(ready)"Install update" else if(offer!=null)"Download" else "Check now")}},dismissButton={OutlinedButton(enabled=!busy,onClick=close){Text("Close")}})
}

@Composable private fun HistoryDialog(d:Dashboard,close:()->Unit,clear:()->Unit){
    var confirmClear by remember{mutableStateOf(false)}
    AlertDialog(onDismissRequest=close,title={Text("Counting history")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Latest 150 changes in this dashboard. Multi-counter actions are grouped.",fontSize=12.sp)
            if(d.history.isEmpty())Text("No recorded changes yet. Older counts are not reconstructed.")
            d.history.asReversed().forEach{event->
                Card(Modifier.fillMaxWidth()){
                    Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                        Text(event.source,fontWeight=FontWeight.Bold)
                        Text(java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.MEDIUM).format(java.util.Date(event.at)),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        event.rolls.forEach{r->Text(r.name+": rolled "+r.result+" ("+r.minimum+"–"+r.maximum+")",fontSize=13.sp)}
                        event.changes.forEach{c->Text(c.name+": "+c.before+" → "+c.after,fontSize=13.sp)}
                    }
                }
            }
            if(confirmClear){
                Text("Clear recorded history? Counts and undo/redo are not changed.")
                Button(modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=MaterialTheme.colorScheme.error,contentColor=MaterialTheme.colorScheme.onError),onClick={clear();confirmClear=false}){Text("Clear history")}
                OutlinedButton(modifier=Modifier.fillMaxWidth(),onClick={confirmClear=false}){Text("Cancel")}
            }else OutlinedButton(modifier=Modifier.fillMaxWidth(),enabled=d.history.isNotEmpty(),onClick={confirmClear=true}){Text("Clear recorded history")}
        }
    },confirmButton={Button(onClick=close){Text("Done")}})
}

@Composable private fun GlassTool(symbol:String,label:String,enabled:Boolean,active:Boolean,click:()->Unit){
    val shape=CircleShape
    Box(Modifier.size(40.dp).padding(2.dp).clip(shape)
        .background(Brush.verticalGradient(listOf(Color.White.copy(alpha=if(active).30f else .15f),Color.White.copy(alpha=if(active).12f else .035f))))
        .border(1.dp,Color.White.copy(alpha=if(active).45f else .18f),shape)
        .clickable(enabled=enabled,role=Role.Button,onClick=click)
        .semantics{contentDescription=label},contentAlignment=Alignment.Center){
        if(symbol=="eye")Canvas(Modifier.size(20.dp)){
            val ink=Color.White.copy(alpha=if(enabled)1f else .32f)
            val eye=androidx.compose.ui.graphics.Path().apply{
                moveTo(0f,size.height*.5f)
                quadraticTo(size.width*.5f,-size.height*.12f,size.width,size.height*.5f)
                quadraticTo(size.width*.5f,size.height*1.12f,0f,size.height*.5f)
                close()
            }
            drawPath(eye,ink,style=androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
            drawCircle(ink,radius=size.width*.13f)
            if(!active)drawLine(ink,Offset(size.width*.1f,size.height*.1f),Offset(size.width*.9f,size.height*.9f),strokeWidth=1.7.dp.toPx())
        }else Text(symbol,color=Color.White.copy(alpha=if(enabled)1f else .32f),fontSize=19.sp,fontWeight=FontWeight.Medium)
    }
}

private fun rgbHex(value:Long)=String.format(java.util.Locale.ROOT,"%06X",value and 0xFFFFFFL)
private fun parseRgb(value:String):Long? {
    val s=value.removePrefix("#")
    if(!s.matches(Regex("[0-9a-fA-F]{6}")))return null
    return s.toLong(16) or 0xFF000000L
}
@Composable private fun BubbleColorEditor(label:String,hex:String,change:(String)->Unit,palette:List<Long>){
    var sliders by remember{mutableStateOf(false)}
    val current=parseRgb(hex)
    Text(label,fontWeight=FontWeight.SemiBold)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly){
        palette.forEach{v->
            Box(Modifier.size(32.dp).clip(CircleShape).background(Color(v.toInt()))
                .border(if(current==v)2.dp else 1.dp,Color.White.copy(alpha=if(current==v)1f else .3f),CircleShape)
                .clickable(role=Role.Button){change(rgbHex(v))}.semantics{contentDescription="Colour #"+rgbHex(v)},contentAlignment=Alignment.Center){
                if(current==v)Text("✓",color=if(v==0xFFFFFFFFL)Color.Black else Color.White)
            }
        }
    }
    OutlinedTextField(hex,{change(it.take(7))},label={Text("Hex RGB")},singleLine=true,isError=current==null,
        supportingText={if(current==null)Text("Enter six hexadecimal digits, e.g. 175CA7")})
    OutlinedButton(modifier=Modifier.fillMaxWidth(),onClick={sliders=!sliders}){Text(if(sliders)"Hide colour mixer" else "Mix custom colour")}
    if(sliders){
        val rgb=current?:0xFF175CA7L
        listOf("Red" to 16,"Green" to 8,"Blue" to 0).forEach{(channel,shift)->
            val level=((rgb shr shift) and 255).toFloat()
            Text(channel)
            Slider(level,{v->
                val mask=255L shl shift
                change(rgbHex((rgb and mask.inv()) or (v.roundToInt().toLong() shl shift)))
            },valueRange=0f..255f)
        }
    }
}


private fun KeyEvent.shortcutValue():Int {
    val mask=(if(isShiftPressed)Shortcuts.SHIFT else 0) or
        (if(isCtrlPressed)Shortcuts.CTRL else 0) or (if(isAltPressed)Shortcuts.ALT else 0) or
        (if(isMetaPressed)Shortcuts.META else 0)
    return Shortcuts.pack(keyCode,mask)
}

@Composable private fun MenuHeading(label:String){
    Text(label,fontSize=14.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.primary)
}
@Composable private fun MenuTabs(items:List<String>,selected:String,choose:(String)->Unit){
    Column(verticalArrangement=Arrangement.spacedBy(3.dp)){
        items.chunked(2).forEach{row->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                row.forEach{label->
                    if(label==selected)Button(onClick={choose(label)},modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=6.dp,vertical=8.dp)){Text(label,fontSize=12.sp,maxLines=1)}
                    else OutlinedButton(onClick={choose(label)},modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=6.dp,vertical=8.dp)){Text(label,fontSize=12.sp,maxLines=1)}
                }
                if(row.size==1)Spacer(Modifier.weight(1f))
            }
        }
    }
}
