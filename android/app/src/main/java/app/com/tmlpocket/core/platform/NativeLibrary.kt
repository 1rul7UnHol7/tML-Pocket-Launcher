package app.com.tmlpocket.core.platform

import android.os.Process

/** Some ARM translation layers omit libdl's ARM32 unwind table lookup. */
internal fun loadNativeLibrary(
    name: String,
    is64Bit: Boolean = Process.is64Bit(),
    load: (String) -> Unit = System::loadLibrary,
) {
    try {
        load(name)
    } catch (error: UnsatisfiedLinkError) {
        if (is64Bit || error.message?.contains("dl_unwind_find_exidx") != true) throw error
        // The provider is global so later dlopen calls from CoreCLR and the JIT see it too.
        load("tml_arm_unwind")
        load(name)
    }
}
