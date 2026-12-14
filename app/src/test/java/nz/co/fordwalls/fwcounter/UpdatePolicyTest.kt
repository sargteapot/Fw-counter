package nz.co.fordwalls.fwcounter
import org.junit.Test
import org.junit.Assert.*
class UpdatePolicyTest {
    private val valid=UpdateOffer(6,"0.1.5-alpha","https://github.com/sargteapot/Fw-counter/releases/download/v0.1.5-alpha/FW-Counter-6.apk","a".repeat(64),7000000)
    @Test fun exactIdentityAndForwardOnly(){
        assertTrue(valid.eligible(5,35))
        assertFalse(valid.eligible(6,35))
        assertFalse(valid.copy(url=valid.url.replace("Fw-counter","other")).eligible(5,35))
        assertFalse(valid.copy(url=valid.url+"?x=1").eligible(5,35))
        assertFalse(valid.copy(hash="unknown").eligible(5,35))
        assertFalse(valid.copy(size=UPDATE_MAX+1).eligible(5,35))
        assertFalse(valid.copy(minSdk=36).eligible(5,35))
    }
    @Test fun redirectsRestricted(){
        val hosts=setOf("github.com","release-assets.githubusercontent.com")
        assertTrue(trustedUrl("https://release-assets.githubusercontent.com/a?x=1",hosts))
        assertFalse(trustedUrl("http://github.com/a",hosts))
        assertFalse(trustedUrl("https://github.com.evil.example/a",hosts))
        assertFalse(trustedUrl("https://evil@github.com/a",hosts))
        assertFalse(trustedUrl("https://github.com:8080/a",hosts))
    }
}
