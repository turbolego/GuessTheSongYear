package com.turbolego.songguesser

import android.view.View

/** Quick squash-and-stretch press reaction, sakuga-style. */
fun View.squash() {
    animate().cancel()
    scaleX = 0.9f
    scaleY = 0.9f
    animate()
        .scaleX(1.08f)
        .scaleY(1.08f)
        .setDuration(90)
        .withEndAction {
            animate().cancel()
            scaleX = 1f
            scaleY = 1f
        }
        .start()
}