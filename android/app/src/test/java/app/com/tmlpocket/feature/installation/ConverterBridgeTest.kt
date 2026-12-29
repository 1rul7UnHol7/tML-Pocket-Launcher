package app.com.tmlpocket.feature.installation

import app.com.tmlpocket.feature.installation.platform.MobileTerrariaPackage
import java.lang.reflect.Modifier
import org.junit.Assert.*
import org.junit.Test

class ConverterBridgeTest {
    @Test fun converterAndProgressCallbackMatchTheNativeSignatures() {
        val bridge = Class.forName("app.com.tmlpocket.feature.installation.MobileTerrariaConverter")
        val callback = MobileTerrariaPackage.Progress::class.java
        val method = bridge.getDeclaredMethod(
            "convertNative", String::class.java, String::class.java, callback, Int::class.javaPrimitiveType,
        )
        assertTrue(Modifier.isNative(method.modifiers))
        assertFalse(Modifier.isStatic(method.modifiers))
        assertEquals(String::class.java, method.returnType)
        val update = callback.getMethod("update", String::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
        assertEquals(Boolean::class.javaPrimitiveType, update.returnType)
    }
}
