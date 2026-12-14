package nz.co.fordwalls.fwcounter

import java.net.URI

internal const val COUNTER_PIN="7f10cf47ffd91d908497f6a39df11d811ebc9ca73ba03f0184c7532ba0b0ab00"
internal const val COUNTER_PACKAGE="nz.co.fordwalls.fwcounter"
internal const val UPDATE_MAX=64L*1024*1024
internal data class UpdateOffer(val code:Long,val version:String,val url:String,val hash:String,val size:Long,val minSdk:Int=26) {
    fun eligible(installed:Long,sdk:Int):Boolean = code in 1..Int.MAX_VALUE.toLong() && code>installed &&
        version.matches(Regex("[0-9]+(?:\\.[0-9]+){1,3}(?:-[A-Za-z0-9.-]+)?")) &&
        hash.matches(Regex("[a-f0-9]{64}")) && size in 1..UPDATE_MAX && minSdk in 26..sdk &&
        url=="https://github.com/sargteapot/Fw-counter/releases/download/v$version/FW-Counter-$code.apk"
}
internal fun trustedUrl(url:String,hosts:Set<String>):Boolean = try {
    val u=URI(url)
    u.scheme=="https" && u.host in hosts && u.port in listOf(-1,443) && u.userInfo==null && u.fragment==null
} catch(_:Exception){false}
