package io.github.motalim_ai.zajil.downloads

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.motalim_ai.zajil.downloads

/**
 * The exact alarm's ring (0.5.0): a scheduled queue's time has come, so it
 * opens and its downloads start by themselves. Only Zajil's own alarm
 * reaches it (not exported); the queue id is all it carries.
 */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val center = context.downloads
        center.openSchedule(intent.getLongExtra(QUEUE, Queue.MAIN))
        center.pump()
    }

    companion object {
        const val QUEUE = "queue"
    }
}
