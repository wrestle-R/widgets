package com.widgets.gallery

internal class UnlockTransitions {
    // The range may begin after the phone was locked, so accept an initial unlock.
    private var awaitingUnlock = true

    fun locked() {
        awaitingUnlock = true
    }

    fun unlocked(): Boolean {
        val count = awaitingUnlock
        awaitingUnlock = false
        return count
    }
}
