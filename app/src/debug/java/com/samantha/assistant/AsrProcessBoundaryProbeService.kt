package com.samantha.assistant

import android.app.Application
import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Parcel
import android.os.Process
import com.samantha.core.CapturedPcm
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors

/** Finite debug-only observation. Normal retirement kills only this validated dedicated process. */
class AsrProcessBoundaryProbeService : Service() {
    private val admission = AsrProcessBoundaryAdmission()
    private val stats = Any()
    private var started = 0
    private var returned = 0
    private var completed = 0
    private val texts = arrayListOf<String>()
    private val wiped = arrayListOf<Boolean>()
    private var pinsVerified = false
    private val worker = Executors.newSingleThreadExecutor { task -> Thread(task, "AsrProcessV5Worker") }
    private val handler = Handler(Looper.getMainLooper()) { message -> receive(message); true }
    private val endpoint = Messenger(handler)
    private val watchdog = Runnable {
        admission.retire()
        killDedicatedProcess()
    }

    override fun onCreate() {
        super.onCreate()
        if (isDedicatedProcess()) handler.postDelayed(watchdog, 60000)
    }

    override fun onBind(intent: Intent?): IBinder = endpoint.binder

    override fun onUnbind(intent: Intent?): Boolean {
        admission.retire()
        // Explicit unbind is the normal kill trigger; an EXIT ACK alone is never death evidence.
        killDedicatedProcess()
        return false
    }

    override fun onDestroy() {
        admission.retire()
        handler.removeCallbacks(watchdog)
        worker.shutdown()
        super.onDestroy()
    }

    private fun isDedicatedProcess(): Boolean = Application.getProcessName() == AsrProcessBoundaryProtocol.PROCESS_NAME

    private fun killDedicatedProcess() {
        if (isDedicatedProcess()) Process.killProcess(Process.myPid())
    }

    private fun receive(request: Message) {
        val target = request.replyTo
        val opcode = request.what
        val shapeStatus = try {
            AsrProcessBoundaryProtocol.requestStatus(request.what, request.sendingUid, Process.myUid(),
                target != null, request.arg1, request.arg2, request.obj != null, request.peekData()?.isEmpty != false)
        } catch (_: RuntimeException) {
            AsrProcessBoundaryProtocol.INVALID_REQUEST
        }
        if (shapeStatus != AsrProcessBoundaryProtocol.OK) {
            if (target != null) reply(target, request.what, shapeStatus)
            return
        }
        if (!isDedicatedProcess()) {
            reply(checkNotNull(target), request.what, AsrProcessBoundaryProtocol.PROCESS)
            return
        }
        when (request.what) {
            AsrProcessBoundaryProtocol.STATUS -> reply(checkNotNull(target), request.what, AsrProcessBoundaryProtocol.OK)
            AsrProcessBoundaryProtocol.EXIT -> {
                admission.retire()
                reply(checkNotNull(target), request.what, AsrProcessBoundaryProtocol.OK)
            }
            else -> {
                val status = admission.admitMode(request.what)
                if (status != AsrProcessBoundaryProtocol.OK) {
                    reply(checkNotNull(target), request.what, status)
                } else {
                    val count = if (request.what == AsrProcessBoundaryProtocol.PAIR) 2 else 1
                    try {
                        worker.execute { decode(count, checkNotNull(target), opcode) }
                    } catch (_: RuntimeException) {
                        admission.complete(false)
                        reply(checkNotNull(target), opcode, AsrProcessBoundaryProtocol.STATE)
                    }
                }
            }
        }
    }

    private fun decode(count: Int, target: Messenger, opcode: Int) {
        var status = AsrProcessBoundaryProtocol.ASSET
        var template: ByteArray? = null
        try {
            val pcmTemplate = AsrProcessBoundaryAssets.prepare(this) { admission.retired }
            template = pcmTemplate
            synchronized(stats) { pinsVerified = true }
            status = AsrProcessBoundaryProtocol.DECODE
            val decoder = VoskOfflineDecoder(this)
            repeat(count) {
                val owned = pcmTemplate.copyOf()
                var entryHeld = false
                var invoked = false
                var normal = false
                var transcript: String? = null
                var actualWipe = false
                val capture = CapturedPcm(owned, owned.size)
                try {
                    check(AsrProcessBoundaryAssets.sha256(owned) == AsrProcessBoundaryAssets.PCM_SHA)
                    if (!admission.beginDecodeEntry()) throw CancellationException()
                    entryHeld = true
                    synchronized(stats) { started++ }
                    invoked = true
                    transcript = decoder.recognize(capture) {
                        // This callback is recognize's first operation. Retirement cannot precede method entry.
                        if (entryHeld) {
                            entryHeld = false
                            admission.enteredDecode()
                        }
                        admission.retired
                    }
                    normal = true
                } finally {
                    if (entryHeld) admission.enteredDecode()
                    if (invoked) {
                        actualWipe = owned.all { it == 0.toByte() }
                        synchronized(stats) {
                            returned++
                            wiped.add(actualWipe)
                            if (normal) {
                                completed++
                                texts.add(checkNotNull(transcript))
                            }
                        }
                    }
                    // Preserve observed wipe failure, then clean the owned diagnostic copy as hygiene.
                    owned.fill(0)
                }
                if (!actualWipe) {
                    status = AsrProcessBoundaryProtocol.CLEANUP
                    throw IllegalStateException()
                }
                check(AsrProcessBoundaryProtocol.validText(checkNotNull(transcript)))
                if (admission.retired) throw CancellationException()
            }
            status = AsrProcessBoundaryProtocol.OK
        } catch (_: Throwable) {
            if (admission.retired) status = AsrProcessBoundaryProtocol.STATE
            // A closed numeric status is the only failure payload. No exception is logged.
        } finally {
            template?.fill(0)
        }
        admission.complete(status == AsrProcessBoundaryProtocol.OK)
        if (!admission.retired) reply(target, opcode, status)
    }

    private fun reply(target: Messenger, opcode: Int, status: Int) {
        val data = synchronized(stats) {
            Bundle().apply {
                putInt("v", 1)
                putInt("status", status)
                putInt("pid", Process.myPid())
                putInt("uid", Process.myUid())
                putString("process", Application.getProcessName())
                putString("state", admission.state)
                putInt("started", started)
                putInt("returned", returned)
                putInt("completed", completed)
                putStringArrayList("texts", ArrayList(texts))
                putBooleanArray("pcmWiped", wiped.toBooleanArray())
                putString("fixtureSha", if (pinsVerified) AsrProcessBoundaryAssets.FIXTURE_SHA else null)
                putString("pcmSha", if (pinsVerified) AsrProcessBoundaryAssets.PCM_SHA else null)
                putString("manifestSha", if (pinsVerified) AsrProcessBoundaryAssets.MANIFEST_SHA else null)
                putString("configSha", if (pinsVerified) AsrProcessBoundaryAssets.CONFIG_SHA else null)
            }
        }
        val response = Message.obtain(null, opcode).apply { this.data = data }
        val parcel = Parcel.obtain()
        try {
            response.writeToParcel(parcel, 0)
            if (!AsrProcessBoundaryProtocol.withinParcelLimit(parcel.dataSize())) {
                admission.retire()
                return
            }
            target.send(response)
        } catch (_: Exception) {
            admission.retire()
        } finally {
            parcel.recycle()
        }
    }
}
