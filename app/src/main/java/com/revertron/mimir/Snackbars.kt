package com.revertron.mimir

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.annotation.StringRes
import com.google.android.material.snackbar.Snackbar

/**
 * User-facing outcome messages.
 *
 * Everything reports through a Snackbar rather than a Toast: many of our
 * strings are longer than the two lines a Toast renders and were simply being
 * cut off. Toast survives only where a Snackbar cannot work at all — a Context
 * with no Activity behind it, or a screen that finish()es itself right after
 * reporting, since a Snackbar dies together with its Activity.
 */

/** Enough for the longest of our strings; beyond that the message wants a dialog. */
private const val MAX_LINES = 4

/** Reports for ~2.75s. The default; use it unless the message is a trivial confirmation. */
fun Context.showSnackbar(text: CharSequence) = snack(text, Snackbar.LENGTH_LONG)

fun Context.showSnackbar(@StringRes resId: Int) = snack(getString(resId), Snackbar.LENGTH_LONG)

/** Reports for ~1.5s. For short confirmations like "Copied to clipboard". */
fun Context.showShortSnackbar(text: CharSequence) = snack(text, Snackbar.LENGTH_SHORT)

fun Context.showShortSnackbar(@StringRes resId: Int) = snack(getString(resId), Snackbar.LENGTH_SHORT)

/**
 * The one sanctioned exception to the rule above: a screen that finish()es
 * itself right after reporting. A Snackbar lives in the Activity's window and
 * would vanish together with it, so these keep a Toast — and, with it, the
 * two-line truncation. Keep such messages short.
 */
fun Context.showToastBeforeFinish(text: CharSequence) =
    Toast.makeText(this, text, Toast.LENGTH_LONG).show()

fun Context.showToastBeforeFinish(@StringRes resId: Int) = showToastBeforeFinish(getString(resId))

private fun Context.snack(text: CharSequence, duration: Int) {
    val activity = findActivity()
    // Some call sites report from a worker thread (staging a file, clearing
    // history), and showing a message is view work — it has to land on the
    // main thread. Toast used to tolerate any Looper thread; a Snackbar won't.
    onMainThread {
        if (activity == null) {
            Toast.makeText(this, text, Toast.LENGTH_LONG).show()
        } else {
            Snackbar.make(activity.findViewById(android.R.id.content), text, duration)
                .setTextMaxLines(MAX_LINES)
                .setAnchorView((activity as? BaseActivity)?.snackbarAnchorView)
                .show()
        }
    }
}

private fun onMainThread(block: () -> Unit) {
    if (Looper.myLooper() == Looper.getMainLooper()) block()
    else Handler(Looper.getMainLooper()).post(block)
}

/** Adapters and helpers get whatever Context the inflater handed them; dig out the Activity. */
private fun Context.findActivity(): Activity? {
    var context: Context? = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}
