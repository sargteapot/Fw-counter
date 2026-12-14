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
