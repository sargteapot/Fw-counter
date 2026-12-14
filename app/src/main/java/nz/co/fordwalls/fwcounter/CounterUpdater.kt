package nz.co.fordwalls.fwcounter

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ApplicationInfo
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.net.ssl.HttpsURLConnection

internal object CounterUpdater {
    private const val API="https://api.github.com/repos/sargteapot/Fw-counter/releases?per_page=20"
    private const val FEED="https://raw.githubusercontent.com/sargteapot/Fw-hubapp/catalogue-live/catalogue-signed.json"
    private const val KEY="MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAElGXAv3iG5tKKVOFUpbgmPEv4LTuiNlHAHAfMwTsBdOHB9Z8yM9EjHmYf58s7z552zPCFFp1SiKxkwMIUPu9stw=="
    private val apkHosts=setOf("github.com","release-assets.githubusercontent.com","objects.githubusercontent.com")
    private fun <T> request(start:String,hosts:Set<String>,redirects:Boolean,read:(InputStream)->T):T {
        var url=start
        repeat(5){
            if(Thread.currentThread().isInterrupted)throw InterruptedIOException()
            if(!trustedUrl(url,hosts))throw SecurityException("Untrusted download address")
            val conn=URL(url).openConnection() as HttpsURLConnection
            conn.instanceFollowRedirects=false;conn.useCaches=false
            conn.connectTimeout=12000;conn.readTimeout=25000
            conn.setRequestProperty("User-Agent","FW-Counter")
            conn.setRequestProperty("Accept",if(hosts.contains("api.github.com"))"application/vnd.github+json" else "application/octet-stream")
            try {
                val code=conn.responseCode
                if(code in listOf(301,302,303,307,308) && redirects){
                    val location=conn.getHeaderField("Location")?:throw IOException("Missing redirect")
                    url=URL(URL(url),location).toString()
                } else {
                    if(code!=200)throw IOException("HTTP $code")
                    return conn.inputStream.use(read)
                }
            }finally{conn.disconnect()}
        }
        throw IOException("Too many redirects")
    }
    private fun readLimited(input:InputStream,max:Int):ByteArray {
        val out=ByteArrayOutputStream();val b=ByteArray(8192)
        while(true){val n=input.read(b);if(n<0)break;if(out.size()+n>max)throw IOException("Response too large");out.write(b,0,n)}
        return out.toByteArray()
    }
    private fun sha(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
    @Suppress("DEPRECATION")
    private fun flags()=if(Build.VERSION.SDK_INT>=28)PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    @Suppress("DEPRECATION")
    private fun code(p:PackageInfo)=if(Build.VERSION.SDK_INT>=28)p.longVersionCode else p.versionCode.toLong()
    @Suppress("DEPRECATION")
    private fun cert(p:PackageInfo):String {
        val signers=if(Build.VERSION.SDK_INT>=28)p.signingInfo?.apkContentsSigners else p.signatures
        if(signers==null||signers.size!=1)throw SecurityException("Unsupported signing identity")
        return sha(signers[0].toByteArray())
    }
    private fun installed(c:Context):PackageInfo {
        val p=c.packageManager.getPackageInfo(c.packageName,flags())
        if(p.packageName!=COUNTER_PACKAGE || cert(p)!=COUNTER_PIN)throw SecurityException("Installed build is not signed with the official Counter key")
        return p
    }
    private fun direct(current:Long):UpdateOffer? {
        val rows=JSONArray(request(API,setOf("api.github.com"),false){readLimited(it,1_048_576).toString(Charsets.UTF_8)})
        val options=mutableListOf<UpdateOffer>()
        for(i in 0 until rows.length()){
            val r=rows.getJSONObject(i)
            if(r.optBoolean("draft",true))continue
            val version=r.optString("tag_name").removePrefix("v")
            val assets=r.getJSONArray("assets")
            for(j in 0 until assets.length()){
                val a=assets.getJSONObject(j)
                if(a.optString("state")!="uploaded")continue
                val match=Regex("FW-Counter-([1-9][0-9]{0,9})\\.apk").matchEntire(a.optString("name"))?:continue
                val n=match.groupValues[1].toLongOrNull()?:continue
                val digest=a.optString("digest")
                if(!digest.startsWith("sha256:"))continue
                val o=UpdateOffer(n,version,a.optString("browser_download_url"),digest.removePrefix("sha256:"),a.optLong("size"))
                if(o.eligible(current,Build.VERSION.SDK_INT))options.add(o)
            }
        }
        if(options.groupBy{it.code}.any{(_,v)->v.distinct().size>1})throw SecurityException("Conflicting release metadata")
        return options.maxByOrNull{it.code}
    }
    private fun catalogue(c:Context,current:Long):UpdateOffer? {
        val raw=request(FEED,setOf("raw.githubusercontent.com"),false){readLimited(it,1_048_576)}
        val envelope=JSONObject(raw.toString(Charsets.UTF_8))
        val payload=Base64.getDecoder().decode(envelope.getString("payload"))
        val pub=KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(KEY)))
        val verifier=Signature.getInstance("SHA256withECDSA");verifier.initVerify(pub);verifier.update(payload)
        if(!verifier.verify(Base64.getDecoder().decode(envelope.getString("signature"))))throw SecurityException("Catalogue signature invalid")
        val root=JSONObject(payload.toString(Charsets.UTF_8));val now=System.currentTimeMillis()/1000
        val seq=root.getLong("sequence");val expires=root.getLong("expiresAt")
        val prefs=c.getSharedPreferences("updater",Context.MODE_PRIVATE)
        if(root.getInt("schema")!=1||seq<=0||seq>now+600||expires<=now||expires<=seq||expires-seq>7*86400||seq<prefs.getLong("catalogue-sequence",0))throw SecurityException("Catalogue is expired or outdated")
        val apps=root.getJSONArray("apps");var app:JSONObject?=null
        for(i in 0 until apps.length()){
            val a=apps.getJSONObject(i)
            if(a.optString("id")=="counter" || a.optString("packageName")==COUNTER_PACKAGE){
                if(app!=null || a.optString("id")!="counter" || a.optString("packageName")!=COUNTER_PACKAGE)throw SecurityException("Ambiguous app identity")
                app=a
            }
        }
        val record=app?:throw IOException("Counter not yet listed in catalogue")
        if(record.optString("status") !in listOf("public","experimental"))throw SecurityException("Counter is not available")
        val rs=record.getJSONArray("releases");val options=mutableListOf<UpdateOffer>()
        for(i in 0 until rs.length()){
            val r=rs.getJSONObject(i)
            if(r.optString("certificateSha256")!=COUNTER_PIN)throw SecurityException("Catalogue signer mismatch")
            val o=UpdateOffer(r.getLong("versionCode"),r.getString("versionName"),r.getString("apkUrl"),r.getString("sha256"),r.getLong("sizeBytes"),r.getInt("minSdk"))
            if(o.eligible(current,Build.VERSION.SDK_INT))options.add(o)
        }
        if(options.groupBy{it.code}.any{(_,v)->v.distinct().size>1})throw SecurityException("Conflicting catalogue releases")
        if(!prefs.edit().putLong("catalogue-sequence",seq).commit())throw IOException("Cannot save catalogue checkpoint")
        return options.maxByOrNull{it.code}
    }
    data class Check(val offer:UpdateOffer?,val source:String)
    fun check(c:Context):Check {
        val current=code(installed(c))
        return try{Check(direct(current),"Official GitHub releases")}
        catch(e:IOException){Check(catalogue(c,current),"Verified FW Hub catalogue")}
    }
    fun obtain(c:Context,o:UpdateOffer,progress:(Int)->Unit):File {
        val current=installed(c)
        if(!o.eligible(code(current),Build.VERSION.SDK_INT))throw SecurityException("Update is not eligible")
        val dir=File(c.cacheDir,"counter-updates")
        if(!dir.isDirectory&&!dir.mkdirs())throw IOException("Update cache unavailable")
        val file=File(dir,"FW-Counter-${o.code}.apk")
        dir.listFiles()?.forEach{it.delete()}
        try {
            val digest=MessageDigest.getInstance("SHA-256")
            request(o.url,apkHosts,true){input->
                FileOutputStream(file).use{out->
                    val b=ByteArray(65536);var total=0L;var last=-1
                    while(true){
                        if(Thread.currentThread().isInterrupted)throw InterruptedIOException()
                        val n=input.read(b);if(n<0)break
                        total+=n
                        if(total>o.size)throw IOException("APK exceeds expected size")
                        digest.update(b,0,n);out.write(b,0,n)
                        val percent=(total*100/o.size).toInt()
                        if(percent!=last){last=percent;progress(percent)}
                    }
                    if(total!=o.size)throw IOException("Incomplete download")
                }
            }
            val hash=digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
            if(hash!=o.hash)throw SecurityException("APK checksum mismatch")
            verifyIdentity(c,file,o)
            return file
        }catch(e:Exception){file.delete();throw e}
    }
    fun verify(c:Context,file:File,o:UpdateOffer){
        if(file.length()!=o.size)throw SecurityException("APK size changed")
        val digest=MessageDigest.getInstance("SHA-256")
        file.inputStream().use{input->val b=ByteArray(65536);while(true){val n=input.read(b);if(n<0)break;digest.update(b,0,n)}}
        if(digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}!=o.hash)throw SecurityException("APK checksum changed")
        verifyIdentity(c,file,o)
    }
    private fun verifyIdentity(c:Context,file:File,o:UpdateOffer){
        if(!o.eligible(code(installed(c)),Build.VERSION.SDK_INT)||file.length()!=o.size)throw SecurityException("Update no longer eligible")
        val p=c.packageManager.getPackageArchiveInfo(file.absolutePath,flags())?:throw SecurityException("APK cannot be read")
        val a=p.applicationInfo?:throw SecurityException("Missing APK information")
        if(p.packageName!=COUNTER_PACKAGE||code(p)!=o.code||p.versionName!=o.version||cert(p)!=COUNTER_PIN||a.minSdkVersion>Build.VERSION.SDK_INT||a.flags and ApplicationInfo.FLAG_DEBUGGABLE!=0)throw SecurityException("APK identity mismatch")
    }
}
