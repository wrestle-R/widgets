package com.widgets.gallery

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal object UpdateChecks {
    private const val periodic = 172
    private const val immediate = 173
    private const val notification = 174
    private const val channel = "app_updates"
    const val available = "available"
    const val open = "com.widgets.gallery.UPDATE"
    fun prefs(context: Context) = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    @Suppress("DEPRECATION")
    fun version(context: Context) = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    fun pending(context: Context) = prefs(context).getString(available, null)
        ?.takeIf { AppUpdates.isNewer(it, version(context)) }

    fun schedule(context: Context) {
        val jobs = context.getSystemService(JobScheduler::class.java)
        fun builder(id: Int) = JobInfo.Builder(id, ComponentName(context, UpdateCheckJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
        if (jobs.getPendingJob(periodic) == null) {
            jobs.schedule(builder(periodic).setPersisted(true).setPeriodic(TimeUnit.HOURS.toMillis(6)).build())
        }
        val age = System.currentTimeMillis() - prefs(context).getLong("checked", 0)
        if (age !in 0 until TimeUnit.MINUTES.toMillis(30) && jobs.getPendingJob(immediate) == null) {
            jobs.schedule(builder(immediate).build())
        }
        notifyIfNeeded(context)
    }

    @Synchronized fun record(context: Context, tag: String?) {
        prefs(context).edit().putString(available, tag).putLong("checked", System.currentTimeMillis()).apply()
        notifyIfNeeded(context)
    }

    @Synchronized fun notifyIfNeeded(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val tag = pending(context)
        if (tag == null) {
            manager.cancel(notification)
            return
        }
        if (prefs(context).getString("notified", null) == tag || !manager.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        manager.createNotificationChannel(NotificationChannel(channel, "App updates", NotificationManager.IMPORTANCE_DEFAULT))
        if (manager.getNotificationChannel(channel)?.importance == NotificationManager.IMPORTANCE_NONE) return
        val launch = PendingIntent.getActivity(context, notification,
            Intent(context, MainActivity::class.java).setAction(open), PendingIntent.FLAG_IMMUTABLE)
        val notice = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_update)
            .setContentTitle("Widgets ${tag.removePrefix("v")} is available")
            .setContentText("See what’s new and download the update.")
            .setContentIntent(launch).setAutoCancel(true).setOnlyAlertOnce(true).build()
        try {
            manager.notify(notification, notice)
            prefs(context).edit().putString("notified", tag).apply()
        } catch (_: SecurityException) {
            // Permission can be revoked while the notification is being prepared.
        }
    }
}

class UpdateCheckJob : JobService() {
    private val executor = Executors.newSingleThreadExecutor()
    private val active = mutableMapOf<Int, JobParameters>()

    override fun onStartJob(params: JobParameters): Boolean {
        active[params.jobId] = params
        executor.execute {
            val result = runCatching { AppUpdates.latest(UpdateChecks.version(this)) }
            mainExecutor.execute {
                if (active[params.jobId] === params) {
                    active.remove(params.jobId)
                    result.onSuccess { UpdateChecks.record(this, it?.tag) }
                    jobFinished(params, result.isFailure)
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        active.remove(params.jobId)
        return true
    }

    override fun onDestroy() {
        active.clear()
        executor.shutdownNow()
        super.onDestroy()
    }
}
