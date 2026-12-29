package app.com.tmlpocket.feature.installation

import app.com.tmlpocket.feature.installation.platform.MobileTerrariaPackage

/** Keep this class and method name aligned with mobile-terraria/jni.cpp and the R8 keep rules. */
internal object MobileTerrariaConverter {
    external fun convertNative(
        workspace: String,
        output: String,
        progress: MobileTerrariaPackage.Progress,
        mode: Int,
    ): String
}
