package com.lampp.nmaxconnect.core.patcher

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import androidx.core.content.IntentCompat
import com.lampp.nmaxconnect.core.di.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Outcome of an [ApkInstaller.install] call. */
sealed interface InstallResult {
    /** The app is installed. */
    data object Success : InstallResult

    /** The rider tapped Cancel in the system prompt. */
    data object Cancelled : InstallResult

    /** An app with this package and another signing key is installed. */
    data class Conflict(val packageName: String?) : InstallResult

    /** Any other failure, with Android's message. */
    data class Failed(val message: String?) : InstallResult
}

/** Installs APKs through a PackageInstaller session. */
@Singleton
class ApkInstaller @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    /** True once the rider allowed "install unknown apps" for NmaxConnect. */
    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    /** Opens Settings, Install unknown apps, for this app. */
    fun allowInstallIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** System uninstall prompt for [packageName], for a signature conflict with an old build. */
    fun uninstallIntent(packageName: String): Intent =
        Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Installs [apk] (a single full APK); suspends until Android reports the outcome. */
    suspend fun install(apk: File): InstallResult {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            .apply { setSize(apk.length()) }
        val sessionId = installer.createSession(params)
        val result = CompletableDeferred<InstallResult>()
        pending[sessionId] = result
        var answered = false
        try {
            withContext(io) {
                installer.openSession(sessionId).use { session ->
                    session.openWrite("base.apk", 0, apk.length()).use { out ->
                        apk.inputStream().use { it.copyTo(out) }
                        session.fsync(out)
                    }
                    val intent = Intent(context, InstallResultReceiver::class.java)
                    val pi = PendingIntent.getBroadcast(
                        context,
                        sessionId,
                        intent,
                        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                    session.commit(pi.intentSender)
                }
            }
            return result.await().also { answered = true }
        } finally {
            pending.remove(sessionId)
            // Cancelled or failed before Android answered: drop the half-written session.
            if (!answered) runCatching { installer.abandonSession(sessionId) }
        }
    }

    internal companion object {
        val pending = ConcurrentHashMap<Int, CompletableDeferred<InstallResult>>()
    }
}

/** Receives PackageInstaller status broadcasts and completes the waiting [ApkInstaller.install]. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                ?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return
        }
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val incompatible = status == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE &&
            message != null && ("UPDATE_INCOMPATIBLE" in message || "signatures do not match" in message)
        val result = when {
            status == PackageInstaller.STATUS_SUCCESS -> InstallResult.Success
            status == PackageInstaller.STATUS_FAILURE_ABORTED -> InstallResult.Cancelled
            status == PackageInstaller.STATUS_FAILURE_CONFLICT || incompatible ->
                InstallResult.Conflict(intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME))
            else -> InstallResult.Failed(message)
        }
        val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        ApkInstaller.pending[id]?.complete(result)
    }
}
