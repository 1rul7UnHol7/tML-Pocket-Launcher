package app.com.tmlpocket.feature.renderers

internal enum class Fna3dVersion(val id: String, val library: String) {
    CURRENT("current", "FNA3D_sdl3"),
    V017("0.1.17", "FNA3D_017"),
    V016("0.1.16", "FNA3D_016");

    val supportsVulkanAstc: Boolean get() = this != V016

    companion object {
        fun find(id: String?): Fna3dVersion? = entries.find { it.id == id }

        fun forLaunch(id: String?, renderer: String, plugins: List<RendererPluginOption>): Fna3dVersion {
            // A plugin may require DXVK even if its package or renderer ID has a different name.
            if (renderer != "native" && renderer != RendererSelection.VULKAN) {
                val plugin = plugins.find { it.identity == renderer } ?: return CURRENT
                if (plugin.backend == RendererBackend.DXVK) return CURRENT
            }
            return find(id) ?: CURRENT
        }
    }
}
