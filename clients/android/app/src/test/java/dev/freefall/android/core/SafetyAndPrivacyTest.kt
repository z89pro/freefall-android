package dev.freefall.android.core

import dev.freefall.android.protocol.Mode
import dev.freefall.android.protocol.SessionCreated
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyAndPrivacyTest {

    @Test
    fun commandGuardEnforcesAllModes() {
        // Dry-run plans only
        val dry = CommandGuard.checkCommand(Mode.DRY_RUN, Mode.DRY_RUN, "tap 100 200", driveConsent = false, targetBound = false)
        assertEquals(GuardDecision.PlanDryRun(listOf("tap 100 200")), dry)

        // Mismatched command mode refused
        val mismatch = CommandGuard.checkCommand(Mode.DRY_RUN, Mode.DRIVE, "tap 100 200", driveConsent = true, targetBound = true)
        assertTrue(mismatch is GuardDecision.Refuse && mismatch.errorCode == "bad_command")

        // Guide refuses every acting command even when bound and consented
        val guideTap = CommandGuard.checkCommand(Mode.GUIDE, null, "tap 10 20", driveConsent = true, targetBound = true)
        assertTrue(guideTap is GuardDecision.Refuse && guideTap.errorCode == "bad_command")
        val guideExplicit = CommandGuard.checkCommand(Mode.GUIDE, Mode.GUIDE, "type \"secret\"", driveConsent = true, targetBound = true)
        assertTrue(guideExplicit is GuardDecision.Refuse && guideExplicit.errorCode == "bad_command")

        // Overlay lines permitted even in Guide mode
        assertEquals(
            GuardDecision.AllowOverlay,
            CommandGuard.checkCommand(Mode.GUIDE, Mode.GUIDE, "circle 50 50 20", driveConsent = false, targetBound = false),
        )
        assertEquals(
            GuardDecision.AllowOverlay,
            CommandGuard.checkCommand(Mode.DRY_RUN, null, "clear", driveConsent = false, targetBound = false),
        )

        // Background requires bound target and permits accessibility only
        val bgUnbound = CommandGuard.checkCommand(Mode.BACKGROUND, null, "press #1", driveConsent = false, targetBound = false)
        assertTrue(bgUnbound is GuardDecision.Refuse && bgUnbound.errorCode == "no_target_app")
        val bgBound = CommandGuard.checkCommand(Mode.BACKGROUND, null, "press #1", driveConsent = false, targetBound = true)
        assertEquals(GuardDecision.AllowAccessibility, bgBound)

        // Drive requires explicit consent
        val driveDenied = CommandGuard.checkCommand(Mode.DRIVE, null, "tap 10 20", driveConsent = false, targetBound = true)
        assertTrue(driveDenied is GuardDecision.Refuse && driveDenied.errorCode == "bad_command")
        val driveAllowed = CommandGuard.checkCommand(Mode.DRIVE, null, "tap 10 20", driveConsent = true, targetBound = false)
        assertEquals(GuardDecision.AllowGesture, driveAllowed)

        assertEquals(ConfirmPolicy.DENY, ConfirmPolicy.DEFAULT)
    }

    @Test
    fun killSwitchRequiresDoublePressWithinWindow() {
        val ks = KillSwitch(doublePressWindowMs = 1000L)
        assertFalse(ks.onDoublePressCandidate(0L))
        assertFalse(ks.isStopped)
        assertFalse(ks.onDoublePressCandidate(1500L)) // too slow: resets window
        assertTrue(ks.onDoublePressCandidate(2200L, "Esc twice"))
        assertTrue(ks.isStopped)
        assertEquals("Esc twice", ks.stoppedReason)
        ks.trigger("other reason")
        assertEquals("Esc twice", ks.stoppedReason)
        ks.reset()
        assertFalse(ks.isStopped)
    }

    @Test
    fun axPrivacyFilterDropsPasswordNodesDescendantsAndForeignPackages() {
        val roots = listOf(
            RawAxNode(
                role = "group",
                packageName = "com.example.app",
                dialog = true,
                title = "Sign in",
                x = 0,
                y = 0,
                w = 1080,
                h = 2400,
                children = listOf(
                    RawAxNode(
                        role = "field",
                        title = "Password",
                        value = "hunter2",
                        isPassword = true,
                        packageName = "com.example.app",
                        x = 100,
                        y = 200,
                        w = 400,
                        h = 60,
                        children = listOf(
                            RawAxNode(
                                role = "text",
                                title = "nested-secret",
                                packageName = "com.example.app",
                                x = 110,
                                y = 210,
                                w = 200,
                                h = 30,
                            ),
                            RawAxNode(
                                role = "button",
                                title = "nested-reveal-secret",
                                packageName = "com.example.app",
                                x = 350,
                                y = 210,
                                w = 40,
                                h = 30,
                            ),
                        ),
                    ),
                    RawAxNode(
                        role = "button",
                        title = "Foreign Button",
                        packageName = "com.other.app",
                        x = 100,
                        y = 300,
                        w = 200,
                        h = 50,
                    ),
                    RawAxNode(
                        role = "button",
                        title = "Offscreen",
                        packageName = "com.example.app",
                        x = 2000,
                        y = 300,
                        w = 200,
                        h = 50,
                    ),
                    RawAxNode(
                        role = "text",
                        title = "Enter account credentials",
                        packageName = "com.example.app",
                        x = 100,
                        y = 100,
                        w = 400,
                        h = 40,
                    ),
                    RawAxNode(
                        role = "button",
                        title = "Disabled Next",
                        enabled = false,
                        packageName = "com.example.app",
                        x = 100,
                        y = 500,
                        w = 200,
                        h = 50,
                    ),
                    RawAxNode(
                        role = "button",
                        title = "Continue",
                        packageName = "com.example.app",
                        x = 100,
                        y = 400,
                        w = 200,
                        h = 50,
                    ),
                ),
            ),
        )

        val table = AxPrivacyFilter.buildElementTable(roots, 1080, 2400, targetPackage = "com.example.app")
        assertFalse(table.truncated)
        assertEquals(3, table.elements.size)
        // Sorted: enabled controls -> disabled controls -> text/image
        assertEquals("Continue", table.elements[0].title)
        assertEquals(1, table.elements[0].n)
        assertEquals("Disabled Next", table.elements[1].title)
        assertEquals(false, table.elements[1].enabled)
        assertEquals("Enter account credentials", table.elements[2].title)
        // Dialog text must not contain password or descendant text
        val dlg = table.elements[0].dialog.orEmpty()
        assertTrue(dlg.contains("Sign in"))
        assertFalse(dlg.contains("hunter2"))
        assertFalse(dlg.contains("nested-secret"))
    }

    @Test
    fun axPrivacyFilterCapsAt150AndSetsTruncated() {
        val many = (0 until 165).map { i ->
            RawAxNode(role = "button", title = "Btn $i", x = 10, y = i * 10, w = 80, h = 20)
        }
        val table = AxPrivacyFilter.buildElementTable(many, 1080, 2400)
        assertEquals(AxPrivacyFilter.MAX_ELEMENTS, table.elements.size)
        assertTrue(table.truncated)
    }

    @Test
    fun frameChangeGateSuppressesUnchangedFramesAndWholeFactorDownscales() {
        val gate = FrameChangeGate(threshold = 0.05, minIntervalMs = 200L, heartbeatMs = 5000L)
        val blank = ByteArray(100) { 10 }
        val r1 = gate.evaluate(blank, 10, 10, timestampMs = 0L)
        assertTrue(r1.shouldSend)

        // Identical frame suppressed
        val r2 = gate.evaluate(blank, 10, 10, timestampMs = 300L)
        assertFalse(r2.shouldSend)

        // Large change but inside minInterval suppressed
        val changed = blank.copyOf()
        for (i in 0 until 20) changed[i] = 200.toByte()
        val r3 = gate.evaluate(changed, 10, 10, timestampMs = 100L)
        assertFalse(r3.shouldSend)

        // Same large change after minInterval sent with changedRect
        val r4 = gate.evaluate(changed, 10, 10, timestampMs = 350L)
        assertTrue(r4.shouldSend)
        assertTrue(r4.changedRect!!.size == 4)

        // Heartbeat sends identical frame after heartbeatMs
        val r5 = gate.evaluate(changed, 10, 10, timestampMs = 6000L)
        assertTrue(r5.shouldSend)

        // Whole-factor downscale helper
        assertEquals(FrameDimensions(1080, 2400, 1), FrameChangeGate.wholeFactorDownscale(1080, 2400, 1280))
        assertEquals(FrameDimensions(1280, 720, 2), FrameChangeGate.wholeFactorDownscale(2560, 1440, 1280))
        assertEquals(FrameDimensions(960, 540, 2), FrameChangeGate.wholeFactorDownscale(1920, 1080, 1280))
    }

    @Test
    fun consentStoreAndDisclosureMatchRustSemantics() {
        val store = ConsentStore(InMemoryConsentPersistence())
        // First run always requires consent even when no hosted recipients exist
        assertTrue(store.needsConsent(emptyList()))
        store.accept(emptyList())
        assertFalse(store.needsConsent(emptyList()))

        val created = SessionCreated(
            session = "s_1",
            brain = "freefall/0.2",
            provider = "anthropic:claude-sonnet-5",
            decider = "openai:gpt-6-luna",
            stt = "openai:gpt-4o-mini-transcribe",
            voiceLocal = false,
        )
        val localReport = RecipientDisclosure.buildReport(created, "ws://127.0.0.1:8765/v1/session", store)
        assertEquals(listOf("Anthropic", "OpenAI"), localReport.recipients)
        assertFalse(localReport.isCleartextRemote)
        assertTrue(store.needsConsent(localReport.recipients))

        store.accept(localReport.recipients)
        assertFalse(store.needsConsent(localReport.recipients))

        // Remote LAN brain adds itself as a new recipient and flags cleartext
        val remoteReport = RecipientDisclosure.buildReport(created, "ws://gpu-box.lan:8765/v1/session", store)
        assertTrue(remoteReport.recipients.contains("the brain at gpu-box.lan"))
        assertTrue(remoteReport.isCleartextRemote)
        assertEquals(listOf("the brain at gpu-box.lan"), remoteReport.newRecipients)
        assertTrue(store.needsConsent(remoteReport.recipients))

        // Routed model naming
        assertEquals("OpenRouter (Google model)", RecipientDisclosure.recipient("structured:openrouter:google/gemini-2.5-flash"))
        assertNull(RecipientDisclosure.recipient("ollama:qwen2.5vl:7b"))
        assertNull(RecipientDisclosure.recipient("whisper-local"))

        store.revokeAll()
        assertTrue(store.needsConsent(emptyList()))
    }
}
