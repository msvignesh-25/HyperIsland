package com.custom.hyperisland

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import java.io.File

/**
 * 100% offline local APK update checker & installer.
 * Inspects APK files in Downloads or picked via the system document picker,
 * compares versionCode against the installed app, and launches the native installer via FileProvider.
 */
object LocalApkUpdater {

    data class ApkCandidate(
        val file: File,
        val packageName: String,
        val versionCode: Long,
        val versionName: String
    )

    fun getCurrentVersionInfo(context: Context): Pair<Long, String> {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(0L)
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
        val code = PackageInfoCompat.getLongVersionCode(info)
        val name = info.versionName ?: "0.1"
        return code to name
    }

    fun scanDownloadsForUpdate(context: Context): ApkCandidate? {
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (downloadsDir == null || !downloadsDir.exists() || !downloadsDir.isDirectory) return null

        val (currentCode, _) = getCurrentVersionInfo(context)
        val apkFiles = downloadsDir.listFiles { file ->
            file.isFile && file.name.endsWith(".apk", ignoreCase = true)
        } ?: return null

        return apkFiles
            .mapNotNull { inspectApkFile(context, it) }
            .filter { it.packageName == context.packageName && it.versionCode > currentCode }
            .maxByOrNull { it.versionCode }
    }

    fun inspectPickedUri(context: Context, uri: Uri): ApkCandidate? {
        return try {
            val dest = File(context.cacheDir, "pending_update.apk")
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output ->
                    input.copyTo(output)
                }
            } ?: return null
            inspectApkFile(context, dest)
        } catch (_: Exception) {
            null
        }
    }

    private fun inspectApkFile(context: Context, file: File): ApkCandidate? {
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageArchiveInfo(
                    file.absolutePath,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
            } ?: return null

            val code = PackageInfoCompat.getLongVersionCode(info)
            val name = info.versionName ?: "unknown"
            ApkCandidate(
                file = file,
                packageName = info.packageName,
                versionCode = code,
                versionName = name
            )
        } catch (_: Exception) {
            null
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return context.packageManager.canRequestPackageInstalls()
    }

    fun launchInstaller(context: Context, apkFile: File): Boolean {
        if (!canInstallPackages(context)) return false
        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return true
    }
}
