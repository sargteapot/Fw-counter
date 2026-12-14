package nz.co.fordwalls.fwcounter

/** Android key codes, deliberately excluding system/navigation/power shortcuts. */
internal object PhysicalKeys {
    val mediaCodes=setOf(79,85,86,87,88,89,90,126,127)
    val quickCodes=listOf(24,25,87,88,85,126,127,62,66,21,22,19,20)
    fun allowed(code:Int)=code in mediaCodes || code in 7..16 || code in 19..25 ||
        code in 29..56 || code in setOf(57,58,61,62,66,67,68,69,70,71,72,73,74,75,76,77,81,82,92,93,111,112,122,123,124,143,144,145,146,147,148,149,150,151,152,153,154,155,156,157,158,159,160,161) ||
        code in 131..142
    fun label(code:Int)=when(code){
        24->"Volume up";25->"Volume down";79->"Headset hook";85->"Play / pause";86->"Stop"
        87->"Next track";88->"Previous track";89->"Rewind";90->"Fast forward";126->"Play";127->"Pause"
        62->"Space";66->"Enter";19->"Up arrow";20->"Down arrow";21->"Left arrow";22->"Right arrow"
        in 29..54->('A'+(code-29)).toString()
        in 7..16->(code-7).toString()
        in 131..142->"F"+(code-130)
        else->"Key "+code
    }
}

/** Stable encoding retains all existing unmodified Android key assignments. */
internal object Shortcuts {
    const val SHIFT=1
    const val CTRL=2
    const val ALT=4
    const val META=8
    private val aliases=mapOf(
        "volume up" to 24,"volume down" to 25,"next track" to 87,"next" to 87,
        "previous track" to 88,"previous" to 88,"play/pause" to 85,"play / pause" to 85,
        "play" to 126,"pause" to 127,"stop" to 86,"rewind" to 89,"fast forward" to 90,
        "headset hook" to 79,"space" to 62,"spacebar" to 62,"enter" to 66,"return" to 66,
        "up arrow" to 19,"up" to 19,"down arrow" to 20,"down" to 20,"left arrow" to 21,"left" to 21,
        "right arrow" to 22,"right" to 22,"tab" to 61,"escape" to 111,"esc" to 111,
        "backspace" to 67,"delete" to 112,"home" to 122,"end" to 123,"page up" to 92,"page down" to 93,
        "insert" to 124,"comma" to 55,"period" to 56,"minus" to 69,"equals" to 70,
        "left bracket" to 71,"right bracket" to 72,"backslash" to 73,"semicolon" to 74,
        "apostrophe" to 75,"slash" to 76,"grave" to 68,"plus" to 81)
    fun pack(code:Int,mods:Int)=code or (mods shl 16)
    fun code(value:Int)=value and 0xffff
    fun mods(value:Int)=value ushr 16
    fun valid(value:Int)=mods(value) in 0..15 && PhysicalKeys.allowed(code(value))
    fun label(value:Int):String{
        val parts=mutableListOf<String>()
        val mask=mods(value)
        if(mask and CTRL!=0)parts.add("Ctrl")
        if(mask and ALT!=0)parts.add("Alt")
        if(mask and SHIFT!=0)parts.add("Shift")
        if(mask and META!=0)parts.add("Meta")
        val c=code(value)
        val named=aliases.entries.firstOrNull{it.value==c}?.key
        val name=when(c){
            85->"Play/Pause";87->"Next track";88->"Previous track"
            in 29..54,in 7..16,in 131..142->PhysicalKeys.label(c)
            else->named?.replaceFirstChar{it.uppercase()}?:PhysicalKeys.label(c)
        }
        return (parts+name).joinToString("-")
    }
    fun parse(raw:String):Int?{
        var s=raw.trim()
        if(s.isEmpty())return null
        var mask=0
        while(true){
            val match=Regex("^(shift|ctrl|control|alt|meta|cmd|command|super|win)\\s*[-+]\\s*",RegexOption.IGNORE_CASE).find(s)?:break
            val flag=when(match.groupValues[1].lowercase()){
                "shift"->SHIFT;"ctrl","control"->CTRL;"alt"->ALT;else->META
            }
            mask=mask or flag
            s=s.substring(match.range.last+1)
        }
        val n=s.lowercase()
        val code=aliases[n]?:when{
            n.length==1 && n[0] in 'a'..'z'->29+(n[0]-'a')
            n.length==1 && n[0] in '0'..'9'->7+(n[0]-'0')
            n.matches(Regex("f(?:[1-9]|1[0-2])"))->130+n.substring(1).toInt()
            n.startsWith("key ")->n.substring(4).toIntOrNull()
            else->null
        }?:return null
        if(code !in 0..65535 || !PhysicalKeys.allowed(code))return null
        return pack(code,mask)
    }
    data class Parsed(val values:List<Int>,val errors:List<String>)
    fun parseList(text:String):Parsed{
        val tokens=text.split(',','\n').map{it.trim()}.filter{it.isNotEmpty()}
        return Parsed(tokens.mapNotNull(::parse).distinct(),tokens.filter{parse(it)==null})
    }
    fun append(text:String,value:Int):String{
        val tokens=text.split(',','\n').map{it.trim()}.filter{it.isNotEmpty()}.toMutableList()
        if(tokens.none{parse(it)==value})tokens.add(label(value))
        return tokens.joinToString(", ")
    }
    fun remove(text:String,value:Int)=text.split(',','\n').map{it.trim()}.filter{it.isNotEmpty() && parse(it)!=value}.joinToString(", ")
}
