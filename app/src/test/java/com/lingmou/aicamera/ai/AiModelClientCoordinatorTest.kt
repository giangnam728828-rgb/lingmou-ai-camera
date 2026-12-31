package com.lingmou.aicamera.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** Model client close must wait for the real final Task terminal state, not executor return. */
class AiModelClientCoordinatorTest {
    private class FakeClient : AutoCloseable {
        val closeCount = AtomicInteger(0)
        override fun close() {
            closeCount.incrementAndGet()
        }
    }

    private class FakeResource : AutoCloseable {
        val closeCount = AtomicInteger(0)
        override fun close() {
            closeCount.incrementAndGet()
        }
    }

    private class ChainFixture {
        val gate = AiFrameGate(minIntervalNanos = Long.MAX_VALUE)
        val generation = gate.newGeneration()
        val permit = gate.tryAcquire(generation)!!
        val resource = FakeResource()
        val job = AiFrameJob(resource, permit, gate)
        val labelTask = FakeTask<List<String>>(emptyList())
        val faceTask = FakeTask<List<String>>(emptyList())
        val completions = mutableListOf<Boolean>()
        val failures = mutableListOf<Throwable>()
    }

    private fun runChain(
        fixture: ChainFixture,
        coordinator: AiModelClientCoordinator,
    ) {
        val runner = AiTaskChainRunner(fixture.gate, watchdogTimeoutMs = 0L)
        runner.run(
            job = fixture.job,
            stages = listOf({ fixture.labelTask }, { fixture.faceTask }),
            onStageResult = { _, _ -> },
            onCompleted = { expired ->
                coordinator.endUse()
                fixture.completions.add(expired)
            },
            onStageFailed = { _, _, expired ->
                coordinator.endUse()
                fixture.failures.add(IllegalStateException(expired.toString()))
            },
        )
    }

    @Test
    fun idleCloseClosesClientImmediatelyAndExactlyOnce() {
        val client = FakeClient()
        val coordinator = AiModelClientCoordinator { client.close() }
        assertTrue(coordinator.isAcceptingNewUses)
        assertTrue(coordinator.requestClose())
        assertEquals(1, client.closeCount.get())
        assertTrue(coordinator.isClosed())
        assertFalse(coordinator.isAcceptingNewUses)
        assertFalse(coordinator.requestClose())
        assertEquals(1, client.closeCount.get())
    }

    @Test
    fun labelPendingMeansModelCannotBeClosedYet() {
        val client = FakeClient()
        val coordinator = AiModelClientCoordinator { client.close() }
        val fixture = ChainFixture()
        assertTrue(coordinator.tryBeginUse())
        runChain(fixture, coordinator)
        assertTrue(coordinator.requestClose())
        assertEquals("label Task is still pending", 0, client.closeCount.get())
        fixture.labelTask.complete(listOf("Person"))
        assertEquals("face Task is still pending", 0, client.closeCount.get())
        fixture.faceTask.complete(listOf("face"))
        assertEquals(1, client.closeCount.get())
        assertEquals(1, fixture.resource.closeCount.get())
    }

    @Test
    fun modelStaysOpenBetweenLabelSuccessAndFaceTerminalState() {
        val client = FakeClient()
        val coordinator = AiModelClientCoordinator { client.close() }
        val fixture = ChainFixture()
        assertTrue(coordinator.tryBeginUse())
        runChain(fixture, coordinator)
        fixture.labelTask.complete(listOf("Person"))
        assertEquals(0, client.closeCount.get())
        coordinator.requestClose()
        assertEquals(0, client.closeCount.get())
        fixture.faceTask.complete(listOf("face"))
        assertEquals(1, client.closeCount.get())
    }

    @Test
    fun labelFailureReleasesLeaseAndClosesPendingClient() {
        val client = FakeClient()
        val coordinator = AiModelClientCoordinator { client.close() }
        val fixture = ChainFixture()
        assertTrue(coordinator.tryBeginUse())
        runChain(fixture, coordinator)
        coordinator.requestClose()
        fixture.labelTask.fail(IllegalStateException("label failed"))
        assertEquals(1, client.closeCount.get())
        assertEquals(1, fixture.resource.closeCount.get())
        assertEquals(1, fixture.failures.size)
    }

    @Test
    fun faceFailureAndCancellationAlsoExecuteFinalClose() {
        val client = FakeClient()
        val coordinator = AiModelClientCoordinator { client.close() }
        val failureFixture = ChainFixture()
        assertTrue(coordinator.tryBeginUse())
        runChain(failureFixture, coordinator)
        coordinator.requestClose()
        failureFixture.labelTask.complete(listOf("Person"))
        failureFixture.faceTask.fail(IllegalStateException("face failed"))
        assertEquals(1, client.closeCount.get())

        val cancelCoordinator = AiModelClientCoordinator { client.close() }
        val cancelFixture = ChainFixture()
        assertTrue(cancelCoordinator.tryBeginUse())
        runChain(cancelFixture, cancelCoordinator)
        cancelCoordinator.requestClose()
        cancelFixture.labelTask.cancelTask()
        assertEquals(2, client.closeCount.get())
    }

    @Test
    fun duplicateCloseRequestsAndDuplicateReleaseCloseExactlyOnce() {
        val client = FakeClient()
        val coordinator = AiModelClientCoordinator { client.close() }
        assertTrue(coordinator.tryBeginUse())
        assertTrue(coordinator.requestClose())
        coordinator.endUse()
        assertEquals(1, client.closeCount.get())
        coordinator.endUse()
        coordinator.requestClose()
        assertEquals(1, client.closeCount.get())
    }

    @Test
    fun closeRequestedEngineRejectsNewAnalysisUses() {
        val client = FakeClient()
        val coordinator = AiModelClientCoordinator { client.close() }
        val fixture = ChainFixture()
        assertTrue(coordinator.tryBeginUse())
        runChain(fixture, coordinator)
        coordinator.requestClose()
        assertFalse(coordinator.tryBeginUse())
        fixture.labelTask.complete(listOf("Sky"))
        fixture.faceTask.complete(listOf("face"))
        assertEquals(1, client.closeCount.get())
        assertFalse(coordinator.tryBeginUse())
    }

    @Test
    fun mlkitAssistantRejectsNewFramesAfterCloseRequest() {
        val assistant = MlKitAiAssistant()
        assertTrue(assistant.isAcceptingNewFrames)
        assistant.requestClose()
        assertFalse(assistant.isAcceptingNewFrames)
        assistant.close()
        assertFalse(assistant.isAcceptingNewFrames)
    }

    @Test
    fun raceBetweenAcquisitionAndCloseRequestIsSafe() {
        val client = FakeClient()
        val coordinator = AiModelClientCoordinator { client.close() }
        // Simulate a close request racing with acquisition: the rejected acquisition must not leak
        // an active count.
        assertTrue(coordinator.tryBeginUse())
        coordinator.requestClose()
        assertFalse(coordinator.tryBeginUse())
        assertEquals(1, coordinator.activeUses())
        coordinator.endUse()
        assertEquals(0, coordinator.activeUses())
        assertEquals(1, client.closeCount.get())
    }
}
