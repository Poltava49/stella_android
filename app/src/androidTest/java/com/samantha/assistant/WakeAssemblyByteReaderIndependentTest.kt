package com.samantha.assistant

import android.os.Handler
import android.os.HandlerThread
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic driver boundary only: no microphone, native decoder or model. */
@RunWith(AndroidJUnit4::class)
class WakeAssemblyByteReaderIndependentTest {
    @Test(timeout = 10000)
    fun byteReadForwardsSameArrayEvenOffsetAndByteCount(): Unit = Worker().use { worker ->
        val driver = ByteDriver()
        val recorder = OwnedCaptureRecorder(worker.handler, driver)
        worker.call {
            recorder.construct(3200)
            val bytes = ByteArray(3204) { 17 }
            driver.byteAction = { destination, offset, count ->
                destination[offset] = 43
                destination[offset + count - 1] = 59
            }
            driver.byteResult = 3198
            assertEquals(3198, recorder.readPcm16(bytes, 2, 3200))
            assertSame(bytes, driver.byteArray)
            assertEquals(2, driver.byteOffset)
            assertEquals(3200, driver.byteCount)
            assertEquals(17.toByte(), bytes[0])
            assertEquals(17.toByte(), bytes[1])
            assertEquals(43.toByte(), bytes[2])
            assertEquals(59.toByte(), bytes[3201])
            assertEquals(17.toByte(), bytes[3202])
            assertEquals(17.toByte(), bytes[3203])
            assertEquals(0, driver.shortCalls)
            assertEquals(CaptureRelease.CONFIRMED, recorder.release())
        }
    }

    @Test(timeout = 10000)
    fun byteReadAcceptsEvenBoundaryRangesAndReturnsDriverByteCounts(): Unit = Worker().use { worker ->
        val driver = ByteDriver()
        val recorder = OwnedCaptureRecorder(worker.handler, driver)
        worker.call {
            recorder.construct(3200)
            val bytes = ByteArray(3200)
            for ((offset, count) in listOf(0 to 2, 0 to 3200, 2 to 3198)) {
                driver.byteResult = count
                assertEquals(count, recorder.readPcm16(bytes, offset, count))
                assertSame(bytes, driver.byteArray)
                assertEquals(offset, driver.byteOffset)
                assertEquals(count, driver.byteCount)
            }
            for (result in listOf(0, 2, 3198, 3200)) {
                driver.byteResult = result
                assertEquals(result, recorder.readPcm16(bytes, 0, 3200))
            }
            assertEquals(7, driver.byteCalls)
            recorder.release()
        }
    }

    @Test(timeout = 10000)
    fun zeroByteRequestsNeverEnterDriverIncludingArrayEndAndLegacyDriver(): Unit = Worker().use { worker ->
        worker.call {
            for (driver in listOf(LegacyDriver(), ByteDriver())) {
                val recorder = OwnedCaptureRecorder(worker.handler, driver)
                recorder.construct(3200)
                val bytes = ByteArray(3200) { 29 }
                assertEquals(0, recorder.readPcm16(bytes, 0, 0))
                assertEquals(0, recorder.readPcm16(bytes, 3200, 0))
                assertEquals(0, recorder.readPcm16(ByteArray(0), 0, 0))
                assertTrue(bytes.all { it == 29.toByte() })
                assertEquals(0, driver.shortCalls)
                if (driver is ByteDriver) assertEquals(0, driver.byteCalls)
                recorder.release()
            }
        }
    }

    @Test(timeout = 10000)
    fun invalidByteRangesRejectBeforeDriverAndLeaveDestinationUntouched(): Unit = Worker().use { worker ->
        val driver = ByteDriver()
        val recorder = OwnedCaptureRecorder(worker.handler, driver)
        worker.call {
            recorder.construct(3200)
            val bytes = ByteArray(3200) { 31 }
            val invalid = listOf(
                -2 to 2, -1 to 2, 1 to 2, 0 to -2, 0 to -1, 0 to 1,
                0 to 3199, 0 to 3202, 2 to 3200, 3202 to 0,
                Int.MAX_VALUE to 2, 0 to Int.MAX_VALUE,
                2 to Int.MAX_VALUE - 1,
            )
            for ((offset, count) in invalid) {
                expect<IllegalArgumentException> { recorder.readPcm16(bytes, offset, count) }
                assertEquals(0, driver.byteCalls)
                assertEquals(0, driver.shortCalls)
                assertTrue(bytes.all { it == 31.toByte() })
            }
            recorder.release()
        }
    }

    @Test(timeout = 10000)
    fun legacyDriverRejectsPositiveByteReadWithoutShortFallback(): Unit = Worker().use { worker ->
        val driver = LegacyDriver()
        val recorder = OwnedCaptureRecorder(worker.handler, driver)
        worker.call {
            recorder.construct(3200)
            val bytes = ByteArray(4) { 37 }
            expect<UnsupportedOperationException> { recorder.readPcm16(bytes, 0, 2) }
            assertEquals(0, driver.shortCalls)
            assertTrue(bytes.all { it == 37.toByte() })
            assertEquals(CaptureRelease.CONFIRMED, recorder.release())
            assertEquals(1, driver.releaseCalls)
        }
    }

    @Test(timeout = 10000)
    fun byteReadRequiresCompletedConstructionAndCannotReviveClosedRecorder(): Unit = Worker().use { worker ->
        val driver = ByteDriver()
        val recorder = OwnedCaptureRecorder(worker.handler, driver)
        worker.call {
            val bytes = ByteArray(2)
            expect<IllegalStateException> { recorder.readPcm16(bytes, 0, 2) }
            driver.constructAction = {
                expect<IllegalStateException> { recorder.readPcm16(bytes, 0, 2) }
                assertEquals(0, driver.byteCalls)
            }
            recorder.construct(3200)
            recorder.release()
            expect<IllegalStateException> { recorder.readPcm16(bytes, 0, 2) }
            expect<IllegalStateException> { recorder.readPcm16(bytes, 0, 0) }
            expect<IllegalStateException> { recorder.construct(3200) }
            assertEquals(0, driver.byteCalls)
            assertEquals(1, driver.releaseCalls)
            assertEquals(CaptureRelease.CONFIRMED, recorder.release())
            assertEquals(1, driver.releaseCalls)
        }
    }

    @Test(timeout = 10000)
    fun releaseOfUnconstructedReservationAlsoClosesByteAdmission(): Unit = Worker().use { worker ->
        val driver = ByteDriver()
        val recorder = OwnedCaptureRecorder(worker.handler, driver)
        worker.call {
            assertEquals(CaptureRelease.CONFIRMED, recorder.release())
            expect<IllegalStateException> { recorder.readPcm16(ByteArray(2), 0, 2) }
            expect<IllegalStateException> { recorder.construct(3200) }
            assertEquals(0, driver.constructCalls)
            assertEquals(0, driver.byteCalls)
            assertEquals(0, driver.releaseCalls)
        }
    }

    @Test(timeout = 10000)
    fun failedConstructionRetainsUnknownAndRejectsByteRead(): Unit = Worker().use { worker ->
        val driver = ByteDriver()
        val recorder = OwnedCaptureRecorder(worker.handler, driver)
        val failure = SecurityException("synthetic construction")
        worker.call {
            driver.constructAction = { throw failure }
            assertSame(failure, expect<SecurityException> { recorder.construct(3200) })
            expect<IllegalStateException> { recorder.readPcm16(ByteArray(2), 0, 2) }
            assertEquals(0, driver.byteCalls)
            assertEquals(CaptureRelease.UNKNOWN, recorder.release())
            assertEquals(1, driver.releaseCalls)
            assertEquals(CaptureRelease.UNKNOWN, recorder.release())
        }
    }

    @Test(timeout = 10000)
    fun wrongWorkerByteReadRejectsBeforeDriverIncludingZeroRequest(): Unit = Worker().use { worker ->
        Worker().use { foreign ->
            val driver = ByteDriver()
            val recorder = OwnedCaptureRecorder(worker.handler, driver)
            val bytes = ByteArray(2) { 41 }
            worker.call { recorder.construct(3200) }
            foreign.call {
                expect<IllegalStateException> { recorder.readPcm16(bytes, 0, 2) }
                expect<IllegalStateException> { recorder.readPcm16(bytes, 0, 0) }
            }
            worker.call {
                assertEquals(0, driver.byteCalls)
                assertTrue(bytes.all { it == 41.toByte() })
                recorder.release()
            }
        }
    }

    @Test(timeout = 10000)
    fun byteDriverFailuresKeepOriginalThrowableAndDoNotInvokeShortFallback(): Unit = Worker().use { worker ->
        worker.call {
            for (failure in listOf(RuntimeException("read"), SecurityException("permission"), AssertionError("fatal"))) {
                val driver = ByteDriver()
                val recorder = OwnedCaptureRecorder(worker.handler, driver)
                recorder.construct(3200)
                val bytes = ByteArray(4) { 47 }
                driver.byteAction = { destination, offset, _ -> destination[offset] = 53; throw failure }
                assertSame(failure, expect<Throwable> { recorder.readPcm16(bytes, 2, 2) })
                assertEquals(53.toByte(), bytes[2])
                assertEquals(47.toByte(), bytes[0])
                assertEquals(1, driver.byteCalls)
                assertEquals(0, driver.shortCalls)
                assertEquals(CaptureRelease.CONFIRMED, recorder.release())
                assertEquals(1, driver.releaseCalls)
            }
        }
    }

    @Test(timeout = 10000)
    fun legacyShortReadStillForwardsSameArrayOffsetAndSampleCount(): Unit = Worker().use { worker ->
        val driver = LegacyDriver()
        val recorder = OwnedCaptureRecorder(worker.handler, driver)
        worker.call {
            recorder.construct(3200)
            val samples = ShortArray(9) { 61 }
            driver.shortResult = 3
            assertEquals(3, recorder.read(samples, 1, 5))
            assertSame(samples, driver.shortArray)
            assertEquals(1, driver.shortOffset)
            assertEquals(5, driver.shortCount)
            assertEquals(1, driver.shortCalls)
            recorder.release()
        }
    }

    private inline fun <reified T : Throwable> expect(block: () -> Unit): T {
        val caught = try { block(); null } catch (error: Throwable) { error }
        assertNotNull("Expected ${T::class.java.name}", caught)
        assertTrue("Expected ${T::class.java.name}, got $caught", caught is T)
        return caught as T
    }

    private class Worker : AutoCloseable {
        private val thread = HandlerThread("byte-reader-independent").apply { start() }
        val handler = Handler(thread.looper)
        fun <T> call(block: () -> T): T {
            val task = FutureTask<T> { block() }
            check(handler.post(task))
            return try { task.get(2, TimeUnit.SECONDS) } catch (error: ExecutionException) {
                throw (error.cause ?: error)
            }
        }
        override fun close() {
            thread.quitSafely()
            thread.join(2000)
            assertFalse("Worker must terminate", thread.isAlive)
        }
    }

    private open class LegacyDriver : RecorderDriver {
        var constructCalls = 0
        var releaseCalls = 0
        var shortCalls = 0
        var shortArray: ShortArray? = null
        var shortOffset = -1
        var shortCount = -1
        var shortResult = 0
        var constructAction: () -> Unit = {}
        private var handle = false
        override fun construct(bufferBytes: Int) { constructCalls++; handle = true; constructAction() }
        override fun hasHandle() = handle
        override fun initialized() = handle
        override fun sessionId() = 71
        override fun recording() = false
        override fun start() = Unit
        override fun read(destination: ShortArray, offset: Int, count: Int): Int {
            shortCalls++; shortArray = destination; shortOffset = offset; shortCount = count
            return shortResult
        }
        override fun routedInput(): CapturePort? = null
        override fun ownConfiguration(): CaptureConfiguration? = null
        override fun stop() = Unit
        override fun release() { releaseCalls++; handle = false }
    }

    private class ByteDriver : LegacyDriver(), Pcm16ByteReader {
        var byteCalls = 0
        var byteArray: ByteArray? = null
        var byteOffset = -1
        var byteCount = -1
        var byteResult = 0
        var byteAction: (ByteArray, Int, Int) -> Unit = { _, _, _ -> }
        override fun readPcm16(destination: ByteArray, offset: Int, count: Int): Int {
            byteCalls++; byteArray = destination; byteOffset = offset; byteCount = count
            byteAction(destination, offset, count)
            return byteResult
        }
    }
}
