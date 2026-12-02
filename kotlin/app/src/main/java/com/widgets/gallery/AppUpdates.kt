package com.widgets.gallery

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal object AppUpdates {
    private const val repository = "wrestle-R/widgets"
    private const val assetName = "widgets.apk"
    private const val maxBytes = 100L * 1024 * 1024
    private val hashPattern = Regex("sha256:[a-f0-9]{64}")
    private val versionPattern = Regex("v?(\\d+)\\.(\\d+)\\.(\\d+)")

    data class Release(val tag: String, val notes: String, val url: String, val size: Long, val digest: String)

    private fun versionParts(value: String): List<Int>? =
        versionPattern.matchEntire(value)?.groupValues?.drop(1)?.map { it.toIntOrNull() ?: return null }

    fun isNewer(tag: String, installed: String): Boolean {
        val candidate = versionParts(tag) ?: return false
        val current = versionParts(installed) ?: return false
        return candidate.zip(current).firstOrNull { (left, right) -> left != right }
            ?.let { (left, right) -> left > right } ?: false
    }

    fun latest(installed: String): Release? = request("https://api.github.com/repos/$repository/releases/latest") {
        if (responseCode == 404) return@request null
        check(responseCode == 200) { "GitHub couldn't check for updates. Try again shortly." }
        val json = inputStream.bufferedReader().use { JSONObject(it.readText()) }
        val tag = json.getString("tag_name")
        if (json.optBoolean("draft") || json.optBoolean("prerelease") || !isNewer(tag, installed)) return@request null
        val assets = json.getJSONArray("assets")
        val asset = (0 until assets.length()).asSequence().map(assets::getJSONObject)
            .firstOrNull { it.optString("name") == assetName && it.optString("state") == "uploaded" }
            ?: error("The latest release doesn't have an Android APK yet.")
        val url = "https://github.com/$repository/releases/download/$tag/$assetName"
        val size = asset.optLong("size")
        val digest = asset.optString("digest")
        check(asset.optString("browser_download_url") == url && size in 1..maxBytes &&
            (digest.isBlank() || hashPattern.matches(digest))) { "GitHub returned invalid APK details." }
        Release(tag, json.optString("body").trim().take(1200), url, size, digest)
    }

    fun directory(context: Context) = File(context.cacheDir, "updates")

    fun download(context: Context, release: Release, cancelled: () -> Boolean, progress: (Int) -> Unit): File {
        val directory = directory(context).apply { mkdirs() }
        val expiry = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        directory.listFiles()?.filter { it.lastModified() < expiry }?.forEach { it.delete() }
        val partial = File.createTempFile("widgets-", ".part", directory)
        val final = File(directory, partial.nameWithoutExtension + ".apk")
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            var size = 0L
            var lastPercent = 0
            request(release.url) {
                check(responseCode == 200) { "The download couldn't start." }
                inputStream.use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(32 * 1024)
                        while (!cancelled()) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            size += count
                            check(size <= release.size) { "The download size doesn't match the release." }
                            output.write(buffer, 0, count)
                            hash.update(buffer, 0, count)
                            val percent = (size * 100 / release.size).toInt()
                            if (percent != lastPercent) {
                                lastPercent = percent
                                progress(percent)
                            }
                        }
                    }
                }
            }
            check(!cancelled())
            val digest = hash.digest().joinToString("") { "%02x".format(it) }
            check(size == release.size && (release.digest.isBlank() || release.digest == "sha256:$digest")) {
                "The downloaded APK didn't pass verification."
            }
            verify(context, partial, release.tag)
            check(partial.renameTo(final)) { "Couldn't save the update." }
            return final
        } finally {
            partial.delete()
        }
    }

    @Suppress("DEPRECATION")
    private fun verify(context: Context, file: File, tag: String) {
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val manager = context.packageManager
        val installed = manager.getPackageInfo(context.packageName, flags)
        val apk = manager.getPackageArchiveInfo(file.path, flags) ?: error("Android couldn't read the APK.")
        fun signers(info: PackageInfo) = info.signingInfo?.apkContentsSigners?.toSet().orEmpty()
        val original = signers(installed)
        check(apk.packageName == context.packageName && original.isNotEmpty() && signers(apk) == original) {
            "The APK's signature doesn't match this installation of Widgets."
        }
        check(apk.longVersionCode > installed.longVersionCode &&
            versionParts(apk.versionName.orEmpty()) == versionParts(tag)) {
            "The APK version doesn't match the update."
        }
    }

    private inline fun <T> request(url: String, read: HttpsURLConnection.() -> T): T {
        val connection = URL(url).openConnection() as HttpsURLConnection
        connection.connectTimeout = 12_000
        connection.readTimeout = 20_000
        connection.setRequestProperty("User-Agent", "Widgets Android")
        return try { connection.read() } finally { connection.disconnect() }
    }
}
