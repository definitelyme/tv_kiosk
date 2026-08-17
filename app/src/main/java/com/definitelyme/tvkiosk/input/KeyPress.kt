package com.definitelyme.tvkiosk.input

/**
 * Framework-free key event. MainActivity translates android.view.KeyEvent into
 * this at the boundary so InputRouter and BackPolicy stay JVM-testable.
 */
data class KeyPress(
    val code: Int,
    val isDown: Boolean,
    val eventTime: Long,
    val repeatCount: Int = 0,
)

enum class Direction { UP, DOWN, LEFT, RIGHT }
