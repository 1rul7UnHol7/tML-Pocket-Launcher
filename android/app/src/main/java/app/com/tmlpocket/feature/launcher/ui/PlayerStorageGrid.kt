package app.com.tmlpocket.feature.launcher.ui

/** Mirrors MobileInventoryLayout. Only the display order changes, never the saved slot IDs. */
internal class PlayerStorageGrid(bank: Int, private val horizontalHotbar: Boolean = false) {
    val bag = bank == 0
    val rows = 5
    val mainColumns = if (bag) 10 else 8
    val columns = mainColumns + if (bag) 2 else 0
    val capacity = mainColumns * rows

    // The two cells above the coin and ammo stacks are labels.
    fun slotAt(row: Int, column: Int): Int? = when {
        column >= mainColumns -> if (row == 0) null else
            capacity + (column - mainColumns) * (rows - 1) + row - 1
        bag && !horizontalHotbar -> column * rows + row
        else -> row * mainColumns + column
    }
}
