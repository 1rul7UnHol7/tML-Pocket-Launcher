package app.com.tmlpocket.core.runtime

import android.os.Process

enum class DotnetRuntime(val major: String, val version: String, val assets: String) {
    NET10("10", "10.0.16", "runtime"),
    NET11_ARM64("11", "11.0.0", "runtime-arm64-net11"),
    NET11_ARM32("11", "11.0.0", "runtime-arm32");

    val archive get() = "$assets/dotnet.tar.xz"
    val cryptoLibrary get() = "shared/Microsoft.NETCore.App/$version/libSystem.Security.Cryptography.Native.Android.so"
    val downloadable get() = this == NET10 || this == NET11_ARM64

    internal fun needsNet11(exitCode: Int) = this == NET10 && exitCode == CORECLR_INIT_FAILURE

    companion object {
        const val FOLLOW_GAME = "game"
        private const val CORECLR_INIT_FAILURE = 0x80008089.toInt()

        val supported: List<DotnetRuntime> by lazy {
            if (Process.is64Bit()) listOf(NET10, NET11_ARM64) else listOf(NET11_ARM32)
        }

        fun forLaunch(major: String, isInstalled: (DotnetRuntime) -> Boolean): DotnetRuntime =
            resolveInstalled(major, supported, isInstalled) ?: select(major, supported)

        fun resolveInstalled(major: String, isInstalled: (DotnetRuntime) -> Boolean): DotnetRuntime? =
            resolveInstalled(major, supported, isInstalled)

        internal fun resolveComponent(
            choice: String,
            gameMajor: String,
            candidates: List<DotnetRuntime>,
            isInstalled: (DotnetRuntime) -> Boolean,
        ): DotnetRuntime? {
            val explicit = candidates.firstOrNull { it.major == choice }
            if (explicit != null) return explicit.takeIf(isInstalled)
            return resolveInstalled(gameMajor, candidates, isInstalled)
        }

        internal fun resolveInstalled(
            major: String,
            candidates: List<DotnetRuntime>,
            isInstalled: (DotnetRuntime) -> Boolean,
        ): DotnetRuntime? {
            val preferred = select(major, candidates)
            if (isInstalled(preferred)) return preferred
            return candidates.firstOrNull(isInstalled)
        }

        fun select(major: String) = select(major, supported)

        internal fun select(major: String, candidates: List<DotnetRuntime>) =
            candidates.firstOrNull { it.major == major } ?: candidates.first()
    }
}
