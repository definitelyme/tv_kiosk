package com.definitelyme.tvkiosk.input

/** Shared recording fake so the input and cursor suites assert the same contract. */
class FakePage(var back: Boolean = false) : PageActions {
    var goBackCalls = 0
    var enterCalls = 0
    val clicks = mutableListOf<Pair<Float, Float>>()
    val hovers = mutableListOf<Pair<Float, Float>>()
    val scrolls = mutableListOf<Pair<Float, Float>>()

    override fun canGoBack() = back

    override fun goBack() {
        goBackCalls++
    }

    override fun sendEnter() {
        enterCalls++
    }

    override fun hover(x: Float, y: Float) {
        hovers.add(x to y)
    }

    override fun click(x: Float, y: Float) {
        clicks.add(x to y)
    }

    override fun scrollBy(dx: Float, dy: Float) {
        scrolls.add(dx to dy)
    }
}

/** Shared recording fake for shell-level effects. */
class FakeShell : ShellActions {
    var exits = 0
    var warns = 0

    override fun exit() {
        exits++
    }

    override fun warnBeforeExit() {
        warns++
    }
}
