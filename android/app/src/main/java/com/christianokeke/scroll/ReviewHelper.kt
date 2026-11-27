package com.christianokeke.scroll

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.google.android.play.core.ktx.launchReview
import com.google.android.play.core.ktx.requestReview
import com.google.android.play.core.review.ReviewManagerFactory
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Port of the iOS ReviewHelper: Google Play's in-app review, asked for after a
 * real moment of use (the reader finished a chapter, or saved a verse or a
 * chapter). It waits for the third such moment, spread over at least two
 * launches or days, never fires in the first launch, and asks at most once per
 * app version. Play decides for itself whether anything is shown (it is
 * quota-limited), so asking is always safe.
 */
object ReviewHelper {
    private const val FILE = "review"
    private const val KEY_LAUNCHES = "launchCount"
    private const val KEY_SUCCESSES = "successCount"
    private const val KEY_FIRST_LAUNCH = "firstSuccessLaunch"
    private const val KEY_FIRST_DAY = "firstSuccessDay"
    private const val KEY_LAST_PROMPTED_VERSION = "lastPromptedVersion"

    private const val REQUIRED_SUCCESSES = 3
    private const val PROMPT_DELAY_MS = 1_500L

    /** How long a chapter has to be open before reaching its end counts as reading it. */
    const val MIN_READING_MS = 20_000L

    private var isPending = false

    fun trackLaunch(context: Context) {
        val prefs = prefs(context)
        prefs.edit { putInt(KEY_LAUNCHES, prefs.getInt(KEY_LAUNCHES, 0) + 1) }
    }

    /** Call on the main thread after the reader finishes a chapter or saves a verse or chapter. */
    fun trackSuccessMoment(activity: Activity?) {
        val host = activity as? ComponentActivity ?: return
        val prefs = prefs(host)
        val version = appVersion(host)
        if (prefs.getString(KEY_LAST_PROMPTED_VERSION, null) == version) return

        val launch = prefs.getInt(KEY_LAUNCHES, 0)
        val today = LocalDate.now().toString()
        val count = prefs.getInt(KEY_SUCCESSES, 0) + 1
        prefs.edit {
            putInt(KEY_SUCCESSES, count)
            if (!prefs.contains(KEY_FIRST_LAUNCH)) {
                putInt(KEY_FIRST_LAUNCH, launch)
                putString(KEY_FIRST_DAY, today)
            }
        }

        val spreadOut = launch > prefs.getInt(KEY_FIRST_LAUNCH, launch) ||
            today != prefs.getString(KEY_FIRST_DAY, today)
        if (launch > 1 && count >= REQUIRED_SUCCESSES && spreadOut && !isPending) requestReview(host, version)
    }

    private fun requestReview(activity: ComponentActivity, version: String) {
        isPending = true
        activity.lifecycleScope.launch {
            try {
                delay(PROMPT_DELAY_MS)
            } finally {
                isPending = false
            }
            // Never over the share sheet, a menu or another app. Nothing is
            // recorded, so the next success tries again.
            if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || !activity.hasWindowFocus()) {
                return@launch
            }
            val manager = ReviewManagerFactory.create(activity)
            try {
                manager.launchReview(activity, manager.requestReview())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("ScrollReview", "In-app review failed: $e")
                return@launch
            }
            // The next version starts counting from zero.
            prefs(activity).edit {
                putString(KEY_LAST_PROMPTED_VERSION, version)
                remove(KEY_SUCCESSES)
                remove(KEY_FIRST_LAUNCH)
                remove(KEY_FIRST_DAY)
            }
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun appVersion(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
}
