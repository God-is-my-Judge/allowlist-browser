package com.example.allowlistbrowser

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ProgressBar

/** Draws the current tab's loading feedback. Navigation owns the reported progress and visibility. */
internal class LoadBar(private val bar: ProgressBar) {
    private var lastReport: Int? = null
    private var motion: AnimatorSet? = null
    private var finishing = false
    private val ease = DecelerateInterpolator()

    init { bar.max = FULL }

    fun show(progress: Int?, finished: Boolean = false) {
        if (progress == null) {
            if (!finishing) {
                if (finished && lastReport != null && ValueAnimator.areAnimatorsEnabled()) finish()
                else hide()
            }
            return
        }

        // Repeated title/address updates aren't new progress reports. Compare reports, not pixels:
        // the displayed bar may already have eased a little ahead during a slow response.
        val previous = lastReport
        val fresh = previous == null || progress < previous
        val target = progress.coerceIn(0, 99) * UNITS
        if (!ValueAnimator.areAnimatorsEnabled()) {
            stopMotion()
            bar.progress = if (fresh) target else maxOf(bar.progress, target)
            bar.visibility = View.VISIBLE
            lastReport = progress
            return
        }
        if (progress == previous) return

        stopMotion()
        lastReport = progress
        if (fresh) bar.progress = target
        bar.visibility = View.VISIBLE
        val reached = maxOf(bar.progress, target)
        // More room before the first response, much less near the end. A stall never fills the bar.
        val headroom = if (progress <= REQUESTED) 13 * UNITS else 5 * UNITS
        val limit = maxOf(reached, (target + headroom).coerceAtMost(97 * UNITS))
        val steps = buildList {
            if (bar.progress < reached) add(toward(reached, 145L))
            if (reached < limit) add(toward(limit, 5400L).apply { startDelay = 320L })
        }
        if (steps.isNotEmpty()) motion = AnimatorSet().apply { playSequentially(steps); start() }
    }

    fun hide() {
        stopMotion()
        lastReport = null
        bar.visibility = View.GONE
        bar.progress = 0
    }

    private fun toward(target: Int, millis: Long) =
        ObjectAnimator.ofInt(bar, "progress", target).apply {
            duration = millis
            interpolator = ease
        }

    private fun finish() {
        stopMotion()
        lastReport = null
        finishing = true
        motion = AnimatorSet().apply { play(toward(FULL, 125L)); start() }
        bar.animate().alpha(0f).setStartDelay(145L).setDuration(165L).withEndAction { hide() }.start()
    }

    private fun stopMotion() {
        motion?.cancel()
        motion = null
        bar.animate().cancel()
        finishing = false
        bar.alpha = 1f
    }

    companion object {
        const val REQUESTED = 15
        private const val UNITS = 10
        private const val FULL = 100 * UNITS
    }
}
