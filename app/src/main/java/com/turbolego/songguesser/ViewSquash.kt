package com.turbolego.songguesser

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.view.View

/** Quick squash-and-stretch press reaction, sakuga-style. */
fun View.squash() {
    animate().cancel()
    scaleX = 0.9f
    scaleY = 0.9f
    val reset = {
        animate().cancel()
        scaleX = 1f
        scaleY = 1f
    }
    animate()
        .scaleX(1.08f)
        .scaleY(1.08f)
        .setDuration(90)
        .setListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(animation: Animator) = reset()
            override fun onAnimationEnd(animation: Animator) = reset()
        })
        .start()
}