package com.widgets.gallery

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal class UpdatePrompt(
    private val activity: Activity,
    private val show: (AlertDialog.Builder) -> AlertDialog,
) {
    @Suppress("DEPRECATION")
    val version: String = activity.packageManager.getPackageInfo(activity.packageName, 0).versionName.orEmpty()

    private val worker = Executors.newSingleThreadExecutor()
    private var dialog: AlertDialog? = null
    private var cancellable: AtomicBoolean? = null
    private var apk: File? = null
    private var installerUri: Uri? = null
    private var requestInFlight = false

    fun check() {
        if (dialog?.isShowing == true || apk != null) return
        run("Checking for updates", "Looking for the latest Widgets release.",
            task = { _, _ -> AppUpdates.latest(version) }) { release ->
            UpdateChecks.record(activity, release?.tag)
            if (release == null) {
                dialog = show(builder("You're up to date").setMessage("Widgets $version is installed.")
                    .setPositiveButton("Close", null))
            } else {
                dialog = show(builder("Widgets ${release.tag.removePrefix("v")} is available")
                    .setMessage(release.notes.ifBlank { "Download the update to install it." })
                    .setNegativeButton("Later", null)
                    .setPositiveButton("Download") { _, _ -> download(release) })
            }
        }
    }

    private fun download(release: AppUpdates.Release) {
        val context = activity.applicationContext
        run("Downloading Widgets", null,
            task = { cancelled, progress -> AppUpdates.download(context, release, cancelled, progress) },
            discard = { it.delete() },
        ) { file ->
            apk = file
            if (activity.packageManager.canRequestPackageInstalls()) install(file) else askForPermission()
        }
    }

    private fun <T> run(
        title: String,
        message: String?,
        task: (() -> Boolean, (Int) -> Unit) -> T,
        discard: (T) -> Unit = {},
        done: (T) -> Unit,
    ) {
        val cancelled = AtomicBoolean()
        cancellable = cancelled
        val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = message != null
            max = 100
            contentDescription = title
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val inset = (24 * resources.displayMetrics.density).toInt()
            setPadding(inset, inset / 2, inset, 0)
            addView(progress)
        }
        val prompt = show(builder(title).setMessage(message).setView(container)
            .setNegativeButton("Cancel") { _, _ -> cancelled.set(true) }
            .setOnCancelListener { cancelled.set(true) })
        dialog = prompt
        worker.execute {
            val result = runCatching {
                task(cancelled::get) { percent ->
                    activity.runOnUiThread { if (!cancelled.get()) progress.progress = percent }
                }
            }
            activity.runOnUiThread {
                if (cancelled.get() || activity.isFinishing || activity.isDestroyed) {
                    result.onSuccess(discard)
                    return@runOnUiThread
                }
                cancellable = null
                dialog = null
                prompt.dismiss()
                result.fold(done) { problem ->
                    val details = if (problem is IOException) "Check your connection and try again."
                        else problem.message?.take(200)
                    failure(title = if (message == null) "Couldn't download the update" else "Couldn't check for updates", details)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun askForPermission() {
        dialog = show(builder("Allow updates from Widgets")
            .setMessage("In Android settings, allow installs from Widgets. Then return here to install the update.")
            .setNegativeButton("Later") { _, _ -> cleanup() }
            .setOnCancelListener { cleanup() }
            .setPositiveButton("Open settings") { _, _ ->
                val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.fromParts("package", activity.packageName, null))
                launch(settings, permissionRequest, "Couldn't open install settings")
            })
    }

    private fun install(file: File) {
        if (!file.isFile) {
            cleanup()
            failure("Couldn't open the update", "Download the update again.")
            return
        }
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.updates", file)
        installerUri = uri
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra(Intent.EXTRA_RETURN_RESULT, true)
        launch(intent, installRequest, "Couldn't open the Android installer")
    }

    @Suppress("DEPRECATION")
    private fun launch(intent: Intent, code: Int, error: String) {
        try {
            activity.startActivityForResult(intent, code)
            requestInFlight = true
        } catch (_: android.content.ActivityNotFoundException) {
            cleanup()
            failure(error, null)
        } catch (_: SecurityException) {
            cleanup()
            failure(error, null)
        }
    }

    fun onResult(request: Int, result: Int) {
        if (request != permissionRequest && request != installRequest) return
        requestInFlight = false
        when (request) {
            permissionRequest -> apk?.let { file ->
                if (activity.packageManager.canRequestPackageInstalls()) install(file) else cleanup()
            }
            installRequest -> {
                cleanup()
                if (result != Activity.RESULT_OK && result != Activity.RESULT_CANCELED) {
                    Toast.makeText(activity, "Android couldn't install the update.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun save(state: Bundle) {
        if (!requestInFlight) return
        state.putString("update-apk", apk?.name)
        state.putString("update-uri", installerUri?.toString())
    }

    fun restore(state: Bundle?) {
        val name = state?.getString("update-apk") ?: return
        if (!Regex("widgets-[0-9]+\\.apk").matches(name)) return
        apk = File(AppUpdates.directory(activity), name).takeIf { it.isFile }
        requestInFlight = true
        installerUri = state.getString("update-uri")?.let(Uri::parse)
    }

    fun close() {
        cancellable?.set(true)
        dialog?.dismiss()
        worker.shutdownNow()
        if (activity.isFinishing || !requestInFlight) cleanup()
    }

    private fun cleanup() {
        installerUri?.let { activity.revokeUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        installerUri = null
        requestInFlight = false
        apk?.delete()
        apk = null
    }

    private fun builder(title: String) = AlertDialog.Builder(activity).setTitle(title)

    private fun failure(title: String, details: String?) {
        dialog = show(builder(title).setMessage(details ?: "Try again.").setNegativeButton("Close", null)
            .setPositiveButton("Try again") { _, _ -> check() })
    }

    private companion object {
        const val permissionRequest = 92
        const val installRequest = 93
    }
}
