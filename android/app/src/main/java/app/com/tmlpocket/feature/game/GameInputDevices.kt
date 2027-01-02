package app.com.tmlpocket.feature.game

/** Tracks the devices used since the last screen press. Only a mouse owns mouse state. */
internal class GameInputDevices(
    private val setKeyboardActive: (Boolean) -> Unit,
    private val clearMouse: () -> Unit,
) {
    private var keyboardId: Int? = null
    private var mouseId: Int? = null
    val active get() = mouseId != null || keyboardId != null

    fun keyboard(id: Int) {
        if (keyboardId == null) setKeyboardActive(true)
        keyboardId = id
    }

    fun mouse(id: Int) {
        if (mouseId != null && mouseId != id) clearMouse()
        mouseId = id
    }

    fun remove(id: Int) {
        if (id == keyboardId) {
            keyboardId = null
            setKeyboardActive(false)
        }
        if (id == mouseId) {
            mouseId = null
            clearMouse()
        }
    }

    fun reset() {
        keyboardId?.let(::remove)
        mouseId?.let(::remove)
    }
}
