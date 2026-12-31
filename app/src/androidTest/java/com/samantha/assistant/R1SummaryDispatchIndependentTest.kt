package com.samantha.assistant

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samantha.core.*
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual source/admission/worker/publication; controlled three-byte model and Engine, no JNI. */
@RunWith(AndroidJUnit4::class)
class R1SummaryDispatchIndependentTest {
    // Independently frozen from approved Q7 JSON and literal R/ChatML, never production renderer.
    private val gold = listOf(
        "249d2dfe99fc69c78a6925a1e5c826c08c0b40e4f8d4bffda4626eb605b122a1" to "643a37fff8f70bbaf93b343f90270cf918cc4b66b0e28ab489168b8f27e739cd",
        "302a6b7b8ac435193df80f6b35895930dc6a820e02a548a01b9ff59f74fa077c" to "448d2b00e723f0ae756d86d21c94533d2bb34e91ac28885acb1af7b2647f7143",
        "076e28ae26ec73609f4ca718d84117da773018bf92f7e945a427e6e970b7db8c" to "e6a45ec029b96c4353e58ed677e5e55a60ab9c9ec7b43ed56d24023907a26fbd",
        "feba30d9c9610f2f9eff4a0a30ee84af05bf72aa58416f8a735adcbe79f23d57" to "d717566f980d15d904a2ed73b100c6b89197bd545554a28520cf9ba56d7652df",
        "a63ef99d21f0ef0d556021f7afd8265afc44a0c3f53820fc62f33143c069ec89" to "306997be05ded4d6d684981b1b1cea3a0b7aa3be69da50a22e3b0070daa30118",
        "2a2a4ff30b483daf25b39a04400d3c116e683d7a3557997ad500db50fc74d4f8" to "b3d1bf75a79f7802d41c0d0b3938869b968e291d280bc1bb181c4282467212f2",
        "c80843c84a07c5970a6e632893e6a9f1837f030614cee2df19561aaaa300e59e" to "83b433840638f3bdb0fa458ef22b49a674d9a213d1e5ac3915f0d693fcb7ac69"
    )
    private fun fixtures() = Q7Protocol.fixtures(InstrumentationRegistry.getInstrumentation().context.assets.open("q7-inputs.json").use { it.readBytes() })
    private class Engine : LocalLlmCoordinator.Engine {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val closes = AtomicInteger()
        val loads = AtomicInteger()
        val captured = AtomicReference<ByteArray>()
        val borrowed = AtomicReference<ByteArray>()
        override fun create() = 71L
        override fun load(handle: Long, path: String): Boolean { loads.incrementAndGet(); return true }
        override fun generate(handle: Long, prompt: ByteArray, callback: (ByteArray) -> Unit): Int {
            calls.incrementAndGet(); captured.set(prompt.copyOf()); borrowed.set(prompt); entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            callback("{\"status\":\"INSUFFICIENT_SOURCE_CONTENT\",\"claims\":[]}".toByteArray())
            return 0
        }
        override fun cancel(handle: Long) {}
        override fun close(handle: Long) { closes.incrementAndGet() }
    }

    @Test fun q7PinsUseTheSameDefaultRendererWithFrozenQuestionAndWrappedDigests() {
        val fixtures = fixtures()
        val pins = Q7Protocol.promptPins(fixtures)
        assertEquals(7, pins.length())
        fixtures.forEachIndexed { index, fixture ->
            val pin = pins.getJSONObject(index)
            assertEquals(fixture.id, pin.getString("id"))
            assertEquals(gold[index].first, pin.getString("canonical_question_sha256"))
            assertEquals(gold[index].second, pin.getString("wrapped_prompt_sha256"))
            assertEquals(gold[index].second, Q7Protocol.hash(fixture.prompt.renderModelPrompt()))
        }
    }

    @Test fun allSevenActualSummaryAdmissionsDispatchDefaultRendererOnceAndPreserveBusyAndRevocationGuards() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val item = checkNotNull(WebSearchResult.validate("Источник", "https://example.com/one", "Фрагмент"))
        val web = webMain { WebSearchCoordinator(WebSearchTestStore(), SearchTransport { request, _, _, gate ->
            check(gate.allowed(request)); WebSearchController.Outcome.Success(listOf(item), 0)
        }, { 1000L }) }
        val session = webMain { web.attach {} }
        val dir = File(app.noBackupFilesDir, "r1-dispatch-${UUID.randomUUID()}")
        check(dir.mkdir())
        val bytes = byteArrayOf(1, 2, 3)
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val store = LocalModelStore(dir, LocalModelStore.Spec(3L, hash))
        store.install(bytes.inputStream(), 3L) { false }
        val next = AtomicReference<Engine>()
        val factoryCalls = AtomicInteger()
        val qaCalls = AtomicInteger()
        val coordinator = LocalLlmCoordinator(app, store, { factoryCalls.incrementAndGet(); checkNotNull(next.get()) },
            inference = InferenceOwnership(), promptBuilder = { qaCalls.incrementAndGet(); error("Summary called Q&A renderer") })
        val owner = coordinator.subscribe { _, _ -> }
        var held: Engine? = null
        try {
            webEventually { webMain { !web.state().busy } }
            webMain { web.edit(session, "Вопрос"); web.review(session); web.confirm(session) }
            webEventually { webMain { !web.state().busy && web.state().state is WebSearchController.State.Results } }
            val access = webMain { SummaryAccess.issueForBinding(checkNotNull(web.registerSourceAuthority(session, item) {})) }
            fixtures().forEachIndexed { index, fixture ->
                val engine = Engine(); held = engine; next.set(engine)
                val finished = CountDownLatch(1)
                val finals = AtomicInteger()
                val terminal = AtomicReference<SummaryTerminal>()
                assertTrue(webMain { coordinator.summarize(owner, fixture.prompt, access, { _, event ->
                    if (event is SummaryEvent.Finished) { terminal.set(event.terminal); finals.incrementAndGet(); finished.countDown() }
                }) } is SummaryAdmission.Accepted)
                assertTrue(engine.entered.await(5, TimeUnit.SECONDS))
                assertEquals(gold[index].second, Q7Protocol.hash(checkNotNull(engine.captured.get())))
                assertEquals(gold[index].first, Q7Protocol.hash(fixture.prompt.question.toByteArray(Charsets.UTF_8)))
                assertTrue(webMain { coordinator.summarize(owner, fixture.prompt, access, { _, _ -> fail("Busy submission published") }) } is SummaryAdmission.Rejected)
                assertEquals(index + 1, factoryCalls.get())
                assertEquals(1, engine.calls.get())
                engine.release.countDown()
                assertTrue(finished.await(5, TimeUnit.SECONDS))
                webEventually { !coordinator.snapshot().busy }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                assertEquals(1, finals.get()); assertEquals(1, engine.closes.get()); assertEquals(1, engine.loads.get())
                assertEquals("{\"status\":\"INSUFFICIENT_SOURCE_CONTENT\",\"claims\":[]}", (terminal.get() as SummaryTerminal.Generated).finalText)
                assertTrue(checkNotNull(engine.borrowed.get()).all { it == 0.toByte() })
                held = null
            }
            webMain { access.revoke() }
            assertTrue(webMain { coordinator.summarize(owner, fixtures().first().prompt, access, { _, _ -> fail("Revoked source published") }) } is SummaryAdmission.Rejected)
            assertEquals(7, factoryCalls.get()); assertEquals(0, qaCalls.get())
        } finally {
            held?.release?.countDown()
            webEventually { !coordinator.snapshot().busy }
            coordinator.unsubscribe(owner); coordinator.shutdownForTests()
            webMain { web.detach(session) }
            webEventually { webMain { !web.state().busy } }
            check(dir.deleteRecursively())
        }
    }
}
