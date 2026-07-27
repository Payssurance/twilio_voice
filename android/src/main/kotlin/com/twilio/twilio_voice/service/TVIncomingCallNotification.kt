package com.twilio.twilio_voice.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.util.Log
import com.twilio.twilio_voice.R
import com.twilio.twilio_voice.types.ContextExtension.appName

/**
 * Posts/cancels the incoming call notification for SELF-MANAGED phone accounts.
 *
 * With a self-managed [android.telecom.PhoneAccount], Telecom does NOT show the system phone
 * (Dialer) incoming call UI. Instead, [android.telecom.Connection.onShowIncomingCallUi] is
 * invoked and the app must post its own full-screen, high-priority incoming call notification
 * (this is the same model WhatsApp/Teams use).
 *
 * Answer/decline actions are wired to the existing [TVConnectionService] intents
 * ([TVConnectionService.ACTION_ANSWER] / [TVConnectionService.ACTION_HANGUP]) so the rest of the
 * call plumbing (Flutter events, foreground service, Twilio accept/reject) is unchanged.
 */
object TVIncomingCallNotification {

    private const val TAG = "TVIncomingCallNotification"

    fun notificationId(callSid: String): Int = callSid.hashCode()

    private fun getOrCreateIncomingCallsChannel(ctx: Context): NotificationChannel {
        val id = "${ctx.packageName}_incoming_calls"
        val name = "Incoming Calls"
        val channel = NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Incoming voice calls"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            enableVibration(true)
        }
        val notificationManager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.createNotificationChannel(channel)
        return channel
    }

    /**
     * Show the full-screen incoming call notification for [callSid] from [caller].
     */
    fun showIncomingCallNotification(ctx: Context, callSid: String, caller: String) {
        Log.d(TAG, "showIncomingCallNotification: callSid: $callSid, caller: $caller")
        val channel = getOrCreateIncomingCallsChannel(ctx)

        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        // Answer -> TVConnectionService.ACTION_ANSWER
        val answerIntent = Intent(ctx, TVConnectionService::class.java).apply {
            action = TVConnectionService.ACTION_ANSWER
            putExtra(TVConnectionService.EXTRA_CALL_HANDLE, callSid)
        }
        val answerPendingIntent = PendingIntent.getService(ctx, notificationId(callSid), answerIntent, flags)

        // Decline -> TVConnectionService.ACTION_HANGUP (rejects the invite while ringing)
        val declineIntent = Intent(ctx, TVConnectionService::class.java).apply {
            action = TVConnectionService.ACTION_HANGUP
            putExtra(TVConnectionService.EXTRA_CALL_HANDLE, callSid)
        }
        val declinePendingIntent = PendingIntent.getService(ctx, notificationId(callSid) + 1, declineIntent, flags)

        // Full screen / content intent -> open the app (shows over keyguard when locked)
        val launchIntent = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val fullScreenPendingIntent = launchIntent?.let {
            PendingIntent.getActivity(ctx, notificationId(callSid) + 2, it, flags)
        }

        val builder = Notification.Builder(ctx, channel.id).apply {
            setSmallIcon(Icon.createWithResource(ctx, ctx.applicationInfo.icon))
            setContentTitle(ctx.appName)
            setContentText(caller)
            setCategory(Notification.CATEGORY_CALL)
            setOngoing(true)
            setAutoCancel(false)
            fullScreenPendingIntent?.let {
                setContentIntent(it)
                setFullScreenIntent(it, true)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val person = Person.Builder()
                    .setName(caller.ifEmpty { "Unknown caller" })
                    .setImportant(true)
                    .build()
                setStyle(Notification.CallStyle.forIncomingCall(person, declinePendingIntent, answerPendingIntent))
            } else {
                addAction(
                    Notification.Action.Builder(
                        Icon.createWithResource(ctx, R.drawable.ic_microphone),
                        ctx.getString(R.string.answer),
                        answerPendingIntent
                    ).build()
                )
                addAction(
                    Notification.Action.Builder(
                        Icon.createWithResource(ctx, R.drawable.ic_microphone),
                        ctx.getString(R.string.decline),
                        declinePendingIntent
                    ).build()
                )
            }
        }

        val notification = builder.build().apply {
            // Loop the ringtone until the notification is cancelled (answer/decline/cancel)
            this.flags = this.flags or Notification.FLAG_INSISTENT
        }

        val notificationManager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(notificationId(callSid), notification)
    }

    /**
     * Cancel the incoming call notification for [callSid], if shown.
     */
    fun cancel(ctx: Context, callSid: String) {
        val notificationManager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancel(notificationId(callSid))
    }
}
