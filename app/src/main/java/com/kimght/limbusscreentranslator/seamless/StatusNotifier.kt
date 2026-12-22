package com.kimght.limbusscreentranslator.seamless

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.kimght.limbusscreentranslator.MainActivity
import com.kimght.limbusscreentranslator.R

/**
 * A quiet, ongoing notification that tells whether the translation works right now: on the
 * game screen and translating, on the game screen with nothing to translate here (menus, battle),
 * paused, waiting for a start from Urban Nightmare, or the game not open. Its button pauses or
 * resumes, like the Quick Settings tile.
 */
class StatusNotifier(private val context: Context) {
    enum class State { PREPARING, TRANSLATING, NOTHING_HERE, PAUSED, WAITING_LAUNCH, NO_GAME, NO_PACK, CAPTURE_FAILS, OCR_FAILS }

    private var last: Pair<State, Boolean>? = null

    /** Posts the state when it changed ([lite] is shown as a note). */
    fun show(state: State, lite: Boolean) {
        if (last == state to lite) return
        last = state to lite
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.status_channel), NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            },
        )
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val toggle = PendingIntent.getBroadcast(
            context, 1,
            Intent(context, ToggleReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val (title, text) = when (state) {
            State.PREPARING -> R.string.status_preparing to R.string.status_preparing_text
            State.TRANSLATING -> R.string.status_translating to R.string.status_translating_text
            State.NOTHING_HERE -> R.string.status_nothing to R.string.status_nothing_text
            State.PAUSED -> R.string.status_paused to R.string.status_paused_text
            State.WAITING_LAUNCH -> R.string.status_waiting to R.string.status_waiting_text
            State.NO_GAME -> R.string.status_no_game to R.string.status_no_game_text
            State.NO_PACK -> R.string.status_error to R.string.status_no_pack_text
            State.CAPTURE_FAILS -> R.string.status_error to R.string.status_capture_text
            State.OCR_FAILS -> R.string.status_error to R.string.status_ocr_text
        }
        val body = context.getString(text) + if (lite) context.getString(R.string.status_lite_suffix) else ""
        val paused = state == State.PAUSED || state == State.WAITING_LAUNCH
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(context.getString(title))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .addAction(0, context.getString(if (paused) R.string.status_action_on else R.string.status_action_pause), toggle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, n) }
    }

    /** The service is off: a plain notification (can be swiped away) that says so. */
    fun stopped() {
        last = null
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val body = context.getString(R.string.status_stopped_text)
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(context.getString(R.string.status_stopped))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, n) }
    }

    fun cancel() {
        last = null
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
    }

    /** The notification's button: pause, or translate the game running now. */
    class ToggleReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (SeamlessTranslationService.isActive(context)) SeamlessTranslationService.setEnabled(context, false)
            else SeamlessTranslationService.startSession(context)
        }
    }

    companion object {
        private const val CHANNEL_ID = "translation_status"
        private const val NOTIFICATION_ID = 0x51A7
    }
}
