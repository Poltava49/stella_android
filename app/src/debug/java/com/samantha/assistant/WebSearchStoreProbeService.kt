package com.samantha.assistant

import android.app.Application
import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import com.samantha.core.WebSearchController as Core
import java.io.File

/** Debug-only, fixed synthetic storage. No caller-selected data or production credentials. */
class WebSearchStoreProbeService : Service() {
    private lateinit var workerThread: HandlerThread
    private lateinit var worker: Handler
    private lateinit var endpoint: Messenger
    private val main = Handler(Looper.getMainLooper())
    private var busy = false
    private var closing = false
    private var configured = false
    private var revision = 0L
    // Only the admitted worker accesses this store; construction is IO-free.
    private val store by lazy {
        AndroidWebSearchCredentialStore(applicationContext, File(noBackupFilesDir, FILE_NAME), ALIAS)
    }
    override fun onCreate() {
        super.onCreate()
        workerThread = HandlerThread("samantha-store-probe").also { it.start() }
        worker = Handler(workerThread.looper)
        endpoint = Messenger(Handler(Looper.getMainLooper()) { request ->
            admit(request)
            true
        })
    }
    override fun onBind(intent: Intent?): IBinder = endpoint.binder
    private fun admit(request: Message) {
        val reply = request.replyTo ?: return
        val valid = try {
            request.what in STATUS..PID && request.arg1 == 0 && request.arg2 == 0 &&
                request.obj == null && (request.peekData()?.isEmpty != false)
        } catch (_: RuntimeException) { false }
        if (!valid) { respond(reply, request.what, false, INVALID_REQUEST); return }
        if (busy || closing) { respond(reply, request.what, false, BUSY); return }
        busy = true
        val command = request.what
        if (!worker.post { execute(command, reply) }) {
            busy = false
            respond(reply, command, false, STORAGE_FAILURE)
        }
    }
    private fun execute(command: Int, reply: Messenger) {
        var ok = false
        var error = STORAGE_FAILURE
        var observed: CredentialStatus? = null
        try {
            if (command == PID || command == EXIT) {
                ok = command == PID || isProbeProcess()
                error = if (ok) OK else STORAGE_FAILURE
            } else {
                val result = when (command) {
                    SEED -> {
                        val key = SYNTHETIC_KEY.toCharArray()
                        try { store.replace(key) } finally { key.fill('\u0000') }
                    }
                    DELETE -> store.delete()
                    else -> store.status()
                }
                if (result is CredentialResult.Success) {
                    observed = result.value
                    ok = true
                    error = OK
                    if (command == READ_MATCH) {
                        ok = false
                        val outcome = store.readForRevision(result.value.revision) { actual ->
                            val expected = SYNTHETIC_KEY.toCharArray()
                            try { ok = actual.contentEquals(expected) } finally { expected.fill('\u0000') }
                            Core.Outcome.Empty
                        }
                        if (outcome is Core.Outcome.Failure && outcome.code != Core.Code.SetupRequired || outcome === Core.Outcome.Cancelled) {
                            ok = false; error = STORAGE_FAILURE
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            ok = false; error = STORAGE_FAILURE
        }
        val finalOk = ok
        val finalError = error
        val finalStatus = observed
        main.post {
            finalStatus?.let { configured = it.configured; revision = it.revision }
            // EXIT cannot admit more work between ACK and process termination.
            closing = command == EXIT && finalOk
            respond(reply, command, finalOk, finalError)
            busy = false
            if (closing && isProbeProcess()) Process.killProcess(Process.myPid())
        }
    }
    private fun isProbeProcess() = Application.getProcessName() == "$packageName:webStoreProbe"
    private fun respond(reply: Messenger, command: Int, ok: Boolean, error: Int) {
        val response = Message.obtain(null, command).apply {
            data = Bundle().apply {
                putBoolean("ok", ok)
                putBoolean("configured", configured)
                putLong("revision", revision)
                putInt("pid", Process.myPid())
                putInt("error", error)
            }
        }
        try { reply.send(response) } catch (_: RemoteException) { /* Client death does not repeat IO. */ }
    }
    override fun onDestroy() {
        closing = true
        // Safe quit drains admitted IO; never interrupt storage or join from main.
        workerThread.quitSafely()
        super.onDestroy()
    }
    internal companion object {
        const val STATUS = 1
        const val SEED = 2
        const val READ_MATCH = 3
        const val DELETE = 4
        const val EXIT = 5
        const val PID = 6
        const val OK = 0
        const val BUSY = 1
        const val INVALID_REQUEST = 2
        const val STORAGE_FAILURE = 3
        const val FILE_NAME = "web-search-test-process-v1"
        const val ALIAS = "samantha.websearch.test.process.v1"
        const val SYNTHETIC_KEY = "SamanthaProcessProbeSyntheticKey73"
    }
}
