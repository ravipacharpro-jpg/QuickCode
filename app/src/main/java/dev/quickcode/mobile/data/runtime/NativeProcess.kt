package dev.quickcode.mobile.data.runtime

import android.os.ParcelFileDescriptor
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

internal object NativeProcess {
    init {
        System.loadLibrary("qcspawn")
    }

    @JvmStatic
    external fun nativeSpawn(argv: Array<String>, env: Array<String>, cwd: String): IntArray?

    @JvmStatic
    external fun nativeSpawnPty(argv: Array<String>, env: Array<String>, cwd: String, rows: Int, cols: Int): IntArray?

    @JvmStatic
    external fun nativeSetPtyWindowSize(fd: Int, rows: Int, cols: Int)

    @JvmStatic
    external fun nativeWaitFor(pid: Int): Int

    @JvmStatic
    external fun nativeSendSignal(pid: Int, signal: Int): Int

    @JvmStatic
    external fun nativeClose(fd: Int)

    fun start(argv: List<String>, environment: Map<String, String>, workingDirectory: String): SpawnedGuestProcess {
        val envArray = environment.entries.map { (k, v) -> "$k=$v" }.toTypedArray()
        val res = nativeSpawn(argv.toTypedArray(), envArray, workingDirectory)
            ?: throw IOException("nativeSpawn failed for ${argv.firstOrNull()}")
        require(res.size == 3) { "Unexpected nativeSpawn result length ${res.size}" }
        return SpawnedGuestProcess(pid = res[0], readFd = res[1], writeFd = res[2])
    }

    fun startPty(
        argv: List<String>,
        environment: Map<String, String>,
        workingDirectory: String,
        rows: Int = 34,
        cols: Int = 80,
    ): SpawnedPtySession {
        val envArray = environment.entries.map { (k, v) -> "$k=$v" }.toTypedArray()
        val res = nativeSpawnPty(argv.toTypedArray(), envArray, workingDirectory, rows, cols)
            ?: throw IOException("nativeSpawnPty failed for ${argv.firstOrNull()}")
        require(res.size == 2) { "Unexpected nativeSpawnPty result length ${res.size}" }
        return SpawnedPtySession(pid = res[0], ptmFd = res[1])
    }
}

internal class SpawnedGuestProcess(
    val pid: Int,
    readFd: Int,
    writeFd: Int,
) {
    private val closeLock = Any()
    private val readPfd = ParcelFileDescriptor.adoptFd(readFd)
    private val writePfd = ParcelFileDescriptor.adoptFd(writeFd)

    val output: InputStream = ParcelFileDescriptor.AutoCloseInputStream(readPfd)
    val input: OutputStream = ParcelFileDescriptor.AutoCloseOutputStream(writePfd)

    @Volatile
    var exited: Boolean = false
        private set

    fun sendSigTerm() {
        if (!exited) NativeProcess.nativeSendSignal(pid, 15)
    }

    fun sendSigKill() {
        if (!exited) NativeProcess.nativeSendSignal(pid, 9)
    }

    fun waitFor(): Int {
        val code = NativeProcess.nativeWaitFor(pid)
        exited = true
        return code
    }

    fun destroy() {
        sendSigKill()
        synchronized(closeLock) {
            runCatching { output.close() }
            runCatching { input.close() }
        }
    }
}

internal class SpawnedPtySession(
    val pid: Int,
    private val ptmFd: Int,
) {
    private val masterPfd = ParcelFileDescriptor.adoptFd(ptmFd)
    val streamIn: InputStream = ParcelFileDescriptor.AutoCloseInputStream(masterPfd)
    val streamOut: OutputStream = java.io.FileOutputStream(masterPfd.fileDescriptor)

    @Volatile
    var exited: Boolean = false
        private set

    fun resize(rows: Int, cols: Int) {
        if (!exited) NativeProcess.nativeSetPtyWindowSize(masterPfd.fd, rows, cols)
    }

    fun sendSignal(sig: Int) {
        if (!exited) NativeProcess.nativeSendSignal(pid, sig)
    }

    fun waitFor(): Int {
        val code = NativeProcess.nativeWaitFor(pid)
        exited = true
        return code
    }

    fun close() {
        sendSignal(9)
        runCatching { masterPfd.close() }
    }
}
