package com.lampp.nmaxconnect.core.patcher

import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.apk.ApkMerger
import app.morphe.patcher.apk.ApkSigner
import app.morphe.patcher.apk.ApkUtils
import app.morphe.patcher.resource.CpuArchitecture
import app.morphe.patches.maps.EmbedGms
import app.morphe.patches.maps.bydNavigationAudioPatch
import app.morphe.patches.maps.deviceCertificationPatch
import app.morphe.patches.maps.gmapsDashPatch
import app.morphe.patches.maps.googleMapsMicroGPatch
import app.morphe.patches.maps.navigationSpeechPatch
import app.morphe.patches.maps.nmaxIconPatch
import app.morphe.patches.maps.noLockScreenPatch
import app.morphe.patches.maps.pictureInPictureSettingPatch
import app.morphe.patches.waze.wazeDashPatch
import app.morphe.patches.waze.wazeNmaxPatch
import java.io.File
import java.security.KeyStore
import java.util.Date
import kotlin.system.exitProcess
import kotlinx.coroutines.runBlocking

/**
 * Main class of the patcher child VM that [PatchRepository] starts with dalvikvm: an app process's heap is capped
 * at dalvik.vm.heapsize (512 MB), and Maps needs about 2.3 GB. Plain JVM code, no android.*.
 * Args: `<package> <input .apk or split bundle> <output .apk> <keystore> <work dir> <abi,abi,...>`.
 * Reports progress on stdout as [PatchProgress] lines.
 */
object PatcherMain {
    // shortcut: every patch in nmax-patches is listed by hand; add new ones here when the bundle grows.
    private val allPatches = setOf(
        wazeNmaxPatch, wazeDashPatch,
        googleMapsMicroGPatch, gmapsDashPatch, deviceCertificationPatch, navigationSpeechPatch, nmaxIconPatch,
        pictureInPictureSettingPatch, bydNavigationAudioPatch, noLockScreenPatch,
    )

    // Any failure must reach the parent, which reads this process's stdout as its log.
    @Suppress("TooGenericExceptionCaught", "PrintStackTrace")
    @JvmStatic
    fun main(args: Array<String>) {
        try {
            run(args[0], File(args[1]), File(args[2]), File(args[3]), File(args[4]), args[5].split(','))
            println(PatchProgress.DONE)
        } catch (e: Throwable) {
            e.printStackTrace(System.out)
            println("${PatchProgress.ERROR}$e")
            exitProcess(1)
        }
    }

    private fun run(pkg: String, input: File, output: File, keystore: File, work: File, abis: List<String>) {
        work.deleteRecursively()
        work.mkdirs()
        val apk = if (input.extension.equals("apk", ignoreCase = true)) {
            input
        } else {
            println(PatchProgress.step(PatchStep.MERGE))
            File(work, "merged.apk").also { ApkMerger().merge(inputFile = input, outputFile = it) }
        }
        println(PatchProgress.step(PatchStep.LOAD))
        val patches = allPatches.filter { patch -> patch.default && patch.compatibility.orEmpty().any { it.packageName == pkg } }
        check(patches.isNotEmpty()) { "no patches for $pkg" }
        val unsigned = File(work, "unsigned.apk")
        apk.copyTo(unsigned, overwrite = true)
        val keep = CpuArchitecture.entries.filter { it.arch in abis }.toSet()
        Patcher(PatcherConfig(apk, File(work, "patcher"), keep)).use { patcher ->
            patcher += patches.toSet()
            val failed = mutableListOf<String>()
            var applied = 0 // only the requested patches count: their dependencies report results too
            runBlocking {
                patcher().collect { result ->
                    val error = result.exception
                    error?.printStackTrace(System.out)
                    if (error != null) failed += result.patch.name.toString()
                    println(PatchProgress.patch(result.patch.name.toString(), error == null))
                    if (result.patch in patches) println(PatchProgress.applied(++applied, patches.size))
                }
            }
            // A half-patched app is no use to the dash.
            check(failed.isEmpty()) { "patches failed: $failed" }
            println(PatchProgress.step(PatchStep.WRITE))
            with(ApkUtils) { patcher.get().applyTo(unsigned) }
        }
        val app = if (googleMapsMicroGPatch in patches) {
            println(PatchProgress.step(PatchStep.EMBED))
            embedMicroG(unsigned, work)
        } else {
            unsigned
        }
        println(PatchProgress.step(PatchStep.SIGN))
        val pair = ApkSigner.readPrivateKeyCertificatePair(loadOrCreateKey(keystore), KEY_ALIAS, KEY_PASSWORD)
        ApkSigner.newApkSigner(KEY_ALIAS, pair).signApk(app, output)
        work.deleteRecursively()
    }

    /** Maps NMAX carries MicroG-RE (bundled with the patches) inside, so the rider installs no second app. */
    private fun embedMicroG(maps: File, work: File): File {
        val microg = File(work, "microg.apk")
        val bundled = checkNotNull(EmbedGms::class.java.getResourceAsStream(EmbedGms.MICROG_RESOURCE)) { "no MicroG in the patches" }
        bundled.use { input -> microg.outputStream().use { input.copyTo(it) } }
        return File(work, "embedded.apk").also { EmbedGms.embed(maps, microg, it) }
    }

    /** One key per phone, kept in NmaxConnect's files, so later patches install over earlier ones. */
    private fun loadOrCreateKey(file: File): KeyStore {
        val store = KeyStore.getInstance("PKCS12")
        if (file.exists()) {
            file.inputStream().use { store.load(it, KEY_PASSWORD.toCharArray()) }
            return store
        }
        store.load(null, null)
        val pair = ApkSigner.newPrivateKeyCertificatePair(KEY_ALIAS, Date(System.currentTimeMillis() + KEY_VALIDITY_MS))
        store.setKeyEntry(KEY_ALIAS, pair.privateKey, KEY_PASSWORD.toCharArray(), arrayOf(pair.certificate))
        file.parentFile?.mkdirs()
        file.outputStream().use { store.store(it, KEY_PASSWORD.toCharArray()) }
        return store
    }

    private const val KEY_ALIAS = "NmaxConnect"

    // The keystore sits in the app's private files; the password only satisfies the KeyStore API.
    private const val KEY_PASSWORD = "nmaxconnect"
    private const val KEY_VALIDITY_MS = 30L * 365 * 24 * 60 * 60 * 1000
}
