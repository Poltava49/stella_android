package com.samantha.assistant

import android.app.Application
import android.app.Activity
import android.os.Bundle
import com.samantha.core.WebSearchController as SearchCore
import com.samantha.core.WebSearchResult
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.SystemClock
import com.samantha.core.RouteEnumeration
import com.samantha.core.RouteFamily
import com.samantha.core.RoutePort
import com.samantha.core.RouteRole
import com.samantha.core.SpeechMessage
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.*

/** Startup-only external ports. No gate, session, coordinator or policy replacement. */
class WakeAssemblyTestApplication : SamanthaApplication() {
    private lateinit var actualPlatform: AndroidWakePlatformPort
    internal val wakeFixture by lazy { WakeAssemblyFixture() }
    override fun onCreate() {
        super.onCreate()
        actualPlatform = AndroidWakePlatformPort(this)
        registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPreCreated(activity: Activity, state: Bundle?) {
                if (activity is VoiceInputActivity && wakeFixture.installed.get()) {
                    activity.searchCoordinatorFactory = { wakeFixture.search }
                    activity.speechFactory = { error("No implicit generic speech in the assembly journey") }
                }
            }
            override fun onActivityCreated(activity: Activity, state: Bundle?) {}
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }
    internal override fun createWakeAssemblyPorts(): WakeAssemblyPorts {
        val f = wakeFixture
        f.installOnce()
        val real = actualPlatform
        return WakeAssemblyPorts(
            clock = SystemClock::elapsedRealtime,
            platform = object : WakeOwnModePlatformPort {
                override fun accessFacts() = real.accessFacts()
                override fun accessFacts(current: WakeOwnModeContext?) = real.accessFacts(current)
                // Only routes are CONTROLLED. Backend.mode does not set AudioManager.mode;
                // actual NORMAL remains a platform fact, not physical own-mode proof.
                override fun routes(): RouteEnumeration {
                    f.routeCatalogReads.incrementAndGet()
                    if (android.os.Looper.myLooper() === android.os.Looper.getMainLooper()) f.routeCatalogMainReads.incrementAndGet()
                    return if (f.catalogAvailable.get()) f.routeEnumerationOverride ?: f.enumeration else RouteEnumeration(emptyList(), emptyList())
                }
                override fun startService(requestId: Long) { f.serviceStarts.incrementAndGet(); real.startService(requestId) }
            },
            model = object : WakeModelPort {
                override fun prepare(isCancelled: () -> Boolean): File {
                    check(!isCancelled())
                    return File(cacheDir, "wake104-controlled-model").apply { check(isDirectory || mkdirs()) }
                }
            },
            capture = f.captureFactory,
            native = f.native,
            navigation = object : WakeNavigationPort {
                private val realNavigation = AndroidWakeNavigationPort(this@WakeAssemblyTestApplication)
                override fun openVoiceInput(lookupId: Long) { f.navigationCalls.incrementAndGet(); realNavigation.openVoiceInput(lookupId) }
            },
        )
    }
    internal override val captureBackendFactory: CaptureBackendFactory
        get() = if (wakeFixture.installed.get()) wakeFixture.captureFactory else super.captureBackendFactory
}

internal class WakeAssemblyFixture {
    companion object { const val INPUT = 1041; const val OUTPUT = 1042 }
    val installed = AtomicBoolean()
    val catalogAvailable = AtomicBoolean(true)
    val enumeration = RouteEnumeration(listOf(RoutePort(INPUT, RouteRole.INPUT, RouteFamily.USB_HEADSET)),
        listOf(RoutePort(OUTPUT, RouteRole.OUTPUT, RouteFamily.USB_HEADSET)))
    // Optional external catalog only; old journeys keep the original immutable default.
    @Volatile var routeEnumerationOverride: RouteEnumeration? = null
    val routeCatalogReads = AtomicInteger()
    val routeCatalogMainReads = AtomicInteger()
    val holdModelCreation = AtomicBoolean(false)
    val modelCreationEntered = CountDownLatch(1)
    val modelCreationRelease = CountDownLatch(1)
    val input = CapturePort(INPUT, AudioDeviceInfo.TYPE_USB_HEADSET, true, false, "CONTROLLED104", "CONTROLLED_ROUTE input")
    val output = CapturePort(OUTPUT, AudioDeviceInfo.TYPE_USB_HEADSET, false, true, "CONTROLLED104", "CONTROLLED_ROUTE output")
    val serviceStarts = AtomicInteger()
    val navigationCalls = AtomicInteger()
    val bytePermits = AtomicInteger()
    val shortPermits = AtomicInteger()
    val byteReads = AtomicInteger()
    val shortSamples = AtomicInteger()
    val decodes = AtomicInteger()
    val recorders = CopyOnWriteArrayList<Driver>()
    val searchRequests = AtomicInteger()
    val sentQueries = CopyOnWriteArrayList<String>()
    val search by lazy {
        val source = checkNotNull(WebSearchResult.validate("Источник104", "https://example.com/source", "Синтетический фрагмент104"))
        WebSearchCoordinator(WebSearchTestStore(), SearchTransport { request, _, cancelled, gate ->
            cancelled.throwIfCancelled(); check(gate.allowed(request))
            searchRequests.incrementAndGet(); sentQueries.add(request.query.value)
            SearchCore.Outcome.Success(listOf(source), 0)
        })
    }
    val fullFactories = AtomicInteger()
    val fullSpeaks = CopyOnWriteArrayList<String>()
    val fullStartedUtterances = CopyOnWriteArrayList<String>()
    val fullDeviceIds = CopyOnWriteArrayList<Int>()
    val fullFactoryActivities = CopyOnWriteArrayList<android.app.Activity>()
    val fullReleases = AtomicInteger()
    val audioReleaseEntered = CountDownLatch(1)
    val decoderReleaseEntered = CountDownLatch(1)
    val audioRelease = CountDownLatch(1)
    val decoderRelease = CountDownLatch(1)
    val holdCleanup = AtomicBoolean(false)
    @Volatile var command = "Запомни: Проверить фильтр Саманты 104"
    private var originalDecoder: DictationCoordinator.Decoder? = null
    private val catalog: (android.app.Activity) -> List<FullSpeechHeadset> = {
        if (catalogAvailable.get()) listOf(FullSpeechHeadset(OUTPUT, "CONTROLLED_CATALOG 104", false)) else emptyList()
    }
    private val fullFactory: (android.app.Activity) -> SpeechDriver = { activity ->
        fullFactories.incrementAndGet(); fullFactoryActivities.add(activity)
        object : SpeechDriver {
            private lateinit var listener: SpeechDriver.Listener
            override fun initialize(listener: SpeechDriver.Listener) {
                this.listener = listener
                listener.onInitialized(null)
            }
            override fun configureRoute(deviceId: Int): Boolean { fullDeviceIds.add(deviceId); return deviceId == OUTPUT }
            override fun routeMatches() = catalogAvailable.get()
            override fun maxTextLength() = 512
            override fun speak(message: SpeechMessage, utteranceId: String): Boolean = error("Generic status is not full-read evidence")
            override fun speakText(chunk: String, utteranceId: String): Boolean {
                check(utteranceId.isNotEmpty())
                fullSpeaks.add(chunk)
                fullStartedUtterances.add(utteranceId)
                listener.onStarted(utteranceId)
                return true
            }
            override fun stop() = true
            override fun shutdown() = true
            override fun releaseRoute(): Boolean { fullReleases.incrementAndGet(); return true }
        }
    }
    fun installOnce() {
        check(installed.compareAndSet(false, true)) { "Composition requires a fresh process" }
        check(FullSpeechEnvironment.factory == null && FullSpeechEnvironment.headsetReader == null)
        check(FullSpeechEnvironment.permissionReader == null && FullSpeechEnvironment.unlockedReader == null)
        originalDecoder = DictationCoordinator.decoder
        DictationCoordinator.decoder = object : DictationCoordinator.Decoder, DictationObservedDecoderFactory {
            private val invocationOrdinals = AtomicInteger()
            private val before = CopyOnWriteArrayList<Pair<Int, DictationNativeSnapshot>>()
            private val after = CopyOnWriteArrayList<Pair<Int, DictationNativeSnapshot>>()
        override fun recognize(context: android.content.Context, pcm: com.samantha.core.CapturedPcm,
            cancelled: () -> Boolean): String = run {
            check(!cancelled()); check(pcm.bytes.isNotEmpty()); decodes.incrementAndGet(); command
        }
        override fun create(port: DictationNativeOperationPort): DictationCoordinator.Decoder {
            val source = this // This exact scoped source-audited body; not an arbitrary delegate.
            return DictationCoordinator.Decoder { context, pcm, cancelled ->
                val ordinal = invocationOrdinals.incrementAndGet()
                before.add(ordinal to port.snapshot())
                var primary: Throwable? = null
                try { source.recognize(context, pcm, cancelled) }
                catch (failure: Throwable) { primary = failure; throw failure }
                finally {
                    try { after.add(ordinal to port.snapshot()) }
                    catch (failure: Throwable) {
                        val original = primary
                        if (original == null) throw failure
                        if (original !== failure) try { original.addSuppressed(failure) }
                        catch (_: Throwable) { /* Observation must not replace the original body failure. */ }
                    }
                }
            }
        }
        }
        FullSpeechEnvironment.factory = fullFactory
        FullSpeechEnvironment.headsetReader = catalog
    }
    fun releaseBarriers() { audioRelease.countDown(); decoderRelease.countDown(); modelCreationRelease.countDown() }
    fun restoreAfterQuiescentCleanup() {
        check(!AudioRuntime.isBusy() && !InferenceRuntime.isBusy()) { "Physical cleanup must precede port restoration" }
        if (FullSpeechEnvironment.factory === fullFactory) FullSpeechEnvironment.factory = null
        if (FullSpeechEnvironment.headsetReader === catalog) FullSpeechEnvironment.headsetReader = null
        originalDecoder?.let { DictationCoordinator.decoder = it }
        // Never reset process admission, owner gates or the application component.
    }
    private fun take(counter: AtomicInteger): Boolean {
        while (true) {
            val old = counter.get()
            if (old <= 0) return false
            if (counter.compareAndSet(old, old - 1)) return true
        }
    }
    val captureFactory = object : CaptureBackendFactory {
        override fun create(context: Context, worker: Handler): CaptureRouteBackend = Backend(worker)
    }
    inner class Backend(private val worker: Handler) : CaptureRouteBackend {
        private var selected: CapturePort? = null
        private var currentMode = AudioManager.MODE_NORMAL
        private var driver: Driver? = null
        override fun communicationOutputs() = listOf(output)
        override fun communicationOutput() = selected
        override fun activeConfigurations(): List<CaptureConfiguration> = driver?.takeIf { it.started.get() }?.let { listOf(it.configuration()) } ?: emptyList()
        override fun mode() = currentMode
        override fun setMode(mode: Int) { currentMode = mode }
        override fun requestFocus(onChange: (Int) -> Unit) = true
        override fun abandonFocus() = true
        override fun registerDevices(onRemoved: (List<Int>) -> Unit) {}
        override fun unregisterDevices() {}
        override fun registerCommunication(onChanged: (CapturePort?) -> Unit) {}
        override fun unregisterCommunication() {}
        override fun selectOutput(output: CapturePort): Boolean {
            if (!catalogAvailable.get() || output.id != OUTPUT) return false
            selected = output; return true
        }
        override fun clearOutput() { selected = null }
        override fun minimumBufferBytes() = 3200
        override fun reserveRecorder(): CaptureRecorder {
            val d = Driver(recorders.size + 1)
            driver = d; recorders.add(d)
            return OwnedCaptureRecorder(worker, d)
        }
    }
    inner class Driver(private val sequence: Int) : RecorderDriver, Pcm16ByteReader {
        val started = AtomicBoolean()
        val released = AtomicInteger()
        @Volatile var emittedBytes: ByteArray? = null
        private var constructed = false
        fun configuration() = CaptureConfiguration(10400 + sequence, input, false)
        override fun construct(bufferBytes: Int) { check(bufferBytes >= 3200); constructed = true }
        override fun hasHandle() = constructed
        override fun initialized() = constructed
        override fun sessionId() = 10400 + sequence
        override fun recording() = started.get()
        override fun start() { check(constructed); started.set(true) }
        override fun readPcm16(destination: ByteArray, offset: Int, count: Int): Int {
            check(offset == 0 && count == 3200)
            byteReads.incrementAndGet()
            if (!take(bytePermits)) return 0
            emittedBytes = destination
            destination[0] = 7; destination[1] = 0
            return 2
        }
        override fun read(destination: ShortArray, offset: Int, count: Int): Int {
            if (!take(shortPermits)) return 0
            destination[offset] = 7; shortSamples.incrementAndGet(); return 1
        }
        override fun routedInput() = input
        override fun ownConfiguration() = configuration()
        override fun stop() { started.set(false) }
        override fun release() {
            if (sequence == 1 && holdCleanup.get()) {
                audioReleaseEntered.countDown()
                check(audioRelease.await(5, TimeUnit.SECONDS))
            }
            released.incrementAndGet(); constructed = false; started.set(false)
        }
    }
    private class Model : WakeNativeDriver.ModelHandle
    private class Recognizer : WakeNativeDriver.RecognizerHandle
    inner class Native : WakeNativeDriver {
        private val model = Model()
        private val recognizer = Recognizer()
        val accepts = AtomicInteger()
        val results = AtomicInteger()
        val recognizerCloses = AtomicInteger()
        val modelCloses = AtomicInteger()
        val modelCreations = AtomicInteger()
        override fun createModel(modelDirectory: File): WakeNativeDriver.ModelHandle {
            modelCreations.incrementAndGet()
            if (holdModelCreation.get()) {
                modelCreationEntered.countDown()
                check(modelCreationRelease.await(5, TimeUnit.SECONDS))
            }
            return model
        }
        override fun createRecognizer(model: WakeNativeDriver.ModelHandle, sampleRate: Float): WakeNativeDriver.RecognizerHandle {
            assertSame(this.model, model); assertEquals(16000f, sampleRate, 0f); return recognizer
        }
        override fun accept(recognizer: WakeNativeDriver.RecognizerHandle, pcm: ByteArray, byteCount: Int): Boolean {
            assertSame(this.recognizer, recognizer); assertEquals(2, byteCount)
            assertSame("Production wake pipeline preserves queue array identity", recorders.first().emittedBytes, pcm)
            accepts.incrementAndGet(); return true
        }
        override fun result(recognizer: WakeNativeDriver.RecognizerHandle): String {
            assertSame(this.recognizer, recognizer); results.incrementAndGet(); return "{\"text\":\"саманта\"}"
        }
        override fun closeRecognizer(recognizer: WakeNativeDriver.RecognizerHandle) {
            assertSame(this.recognizer, recognizer)
            if (holdCleanup.get()) { decoderReleaseEntered.countDown(); check(decoderRelease.await(5, TimeUnit.SECONDS)) }
            recognizerCloses.incrementAndGet()
        }
        override fun closeModel(model: WakeNativeDriver.ModelHandle) { assertSame(this.model, model); modelCloses.incrementAndGet() }
    }
    val native = Native()
}
