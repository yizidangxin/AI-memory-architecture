import core.model.MemoryItem;
import core.model.MemoryLayer;
import core.rules.ConflictResolver;
import core.rules.Ebbinghaus;
import core.store.EventWriter;
import core.rules.ConfirmationService;
import core.rules.SessionDigest;
import core.rules.BackgroundMaintenanceWorker;
import core.store.MemoryStore;
import java.nio.file.Files;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RuleLifecycleTest {
    public static void main(String[] args) throws Exception {
        RuleLifecycleTest tests = new RuleLifecycleTest();
        tests.decayHelpersRespectPolicyAndOrder();
        tests.serverEventsAndRelayValidateIdempotencyScopeAndConfidence();
        tests.conflictResolverUsesEvidenceRankAndDefersTies();
        tests.confirmationRejectsInvalidEvidenceAndCountsOnlyDistinctClaims();
        tests.digestIsIdempotentAndArchivesInsteadOfDanglingEvidence();
        tests.backgroundWorkerIsSingleShotAndRejectsStaleSnapshots();
    }
    @Test void decayHelpersRespectPolicyAndOrder() {
        MemoryItem fading = MemoryItem.of(MemoryLayer.L8_RAW, "daily", .6, 1_000L);
        fading.strengthPolicy = MemoryItem.StrengthPolicy.DAILY_DECAY;
        fading.pinned = false;
        assertTrue(Ebbinghaus.halfLife(fading) > 0);
        assertTrue(Ebbinghaus.timeUntil(fading, .5, 1_000L) > 0);
        assertEquals(Double.POSITIVE_INFINITY, Ebbinghaus.timeUntil(
                MemoryItem.of(MemoryLayer.L0_CONSTRAINT, "pinned", 1, 1_000L), .5, 1_000L));
        fading.createdMs = 900_000_000L; fading.occurredAtMs = 900_000_000L;
        MemoryItem old = MemoryItem.of(MemoryLayer.L8_RAW, "old", .4, 1L);
        old.strengthPolicy = MemoryItem.StrengthPolicy.DAILY_DECAY; old.pinned = false;
        assertEquals(List.of(old), Ebbinghaus.expired(List.of(fading, old), 1_000_000_000L, .1));
        assertEquals(old, Ebbinghaus.sortByRetention(List.of(fading, old), 1_000_000_000L).get(1));
        assertEquals(0.0, Ebbinghaus.timeUntil(fading, 1.0, 900_000_000L));
        MemoryItem lifecycleOnly = MemoryItem.of(MemoryLayer.L2_RELATION, "no decay", .5, 1_000L);
        lifecycleOnly.pinned = false;
        assertEquals(Double.POSITIVE_INFINITY, Ebbinghaus.timeUntil(lifecycleOnly, .5, 1_000L));
    }

    @Test void serverEventsAndRelayValidateIdempotencyScopeAndConfidence() throws Exception {
        MemoryStore store = new MemoryStore(Files.createTempDirectory("relay-rules-"), 101, "npc-b", () -> 100L);
        EventWriter writer = new EventWriter(store, "npc-b", () -> 100L);
        assertNull(writer.recordServerEvent("", "text", .5, 0, 0, 1));
        assertNull(writer.recordServerEvent("bad-text", " ", .5, 0, 0, 1));
        MemoryItem root = writer.recordServerEvent("quest-1", "quest finished", .9, 50, 200, 1, "quest");
        assertNotNull(root);
        assertSame(root, writer.recordServerEvent("quest-1", "duplicate", .1, 0, 0, 1));
        assertNull(writer.recordRelay("bad-recipient", root.id, "npc-a", "npc-a", "heard", 1, 3, .8, 1, 101));
        assertNull(writer.recordRelay("blank-root", " ", "npc-a", "npc-b", "heard", 1, 3, .8, 1, 101));
        assertNull(writer.recordRelay("blank-speaker", root.id, " ", "npc-b", "heard", 1, 3, .8, 1, 101));
        assertNull(writer.recordRelay("blank-text", root.id, "npc-a", "npc-b", " ", 1, 3, .8, 1, 101));
        assertNull(writer.recordRelay("zero-hop", root.id, "npc-a", "npc-b", "heard", 0, 3, .8, 1, 101));
        assertNull(writer.recordRelay("zero-max", root.id, "npc-a", "npc-b", "heard", 1, 0, .8, 1, 101));
        MemoryItem future = writer.recordServerEvent("future", "future event", .5, 1_000, 0, 1);
        assertNull(writer.recordRelay("future-relay", future.id, "npc-a", "npc-b", "heard", 1, 3, .8, 1, 101));
        MemoryItem fiction = MemoryItem.of(MemoryLayer.L4_EVENT, "fiction", .5, 100L);
        fiction.informationType = MemoryItem.InformationType.FICTION; fiction.fictional = true; store.add(fiction);
        assertNull(writer.recordRelay("fiction-relay", fiction.id, "npc-a", "npc-b", "heard", 1, 3, .8, 1, 101));
        assertNull(writer.recordRelay("missing-root", "missing", "npc-a", "npc-b", "heard", 1, 3, .8, 1, 101));
        MemoryItem relay = writer.recordRelay("relay-1", root.id, "npc-a", "npc-b", "heard", 1, 3, .8, 1, 101);
        assertNotNull(relay);
        assertTrue(relay.sourceConfidence <= root.confidence());
        assertSame(relay, writer.recordRelay("relay-1", root.id, "npc-a", "npc-b", "duplicate", 1, 3, .2, 1, 101));
        assertNull(writer.recordRelay("relay-too-far", relay.id, "npc-a", "npc-b", "heard", 4, 3, .8, 1, 101));
        root.propagationHops = 2;
        assertNull(writer.recordRelay("relay-backward", root.id, "npc-a", "npc-b", "heard", 1, 3, .8, 1, 101));
    }

    @Test void conflictResolverUsesEvidenceRankAndDefersTies() throws Exception {
        MemoryStore store = new MemoryStore(Files.createTempDirectory("conflict-rules-"), 102, "npc-a", () -> 100L);
        MemoryItem existing = MemoryItem.of(MemoryLayer.L4_EVENT, "old claim", .5, 10L);
        existing.conflictKey = "player:tea"; existing.sourceType = MemoryItem.SourceType.PLAYER_STATEMENT; store.add(existing);
        MemoryItem tie = MemoryItem.of(MemoryLayer.L4_EVENT, "unclear claim", .5, 10L);
        tie.conflictKey = "player:tea"; tie.sourceType = MemoryItem.SourceType.PLAYER_STATEMENT;
        ConflictResolver.apply(store, tie, 100L);
        assertTrue(existing.conflictPending); assertTrue(tie.conflictPending);
        store.add(tie);
        MemoryItem server = MemoryItem.of(MemoryLayer.L4_EVENT, "server claim", .8, 11L);
        server.conflictKey = "player:tea"; server.sourceType = MemoryItem.SourceType.SERVER_EVENT;
        ConflictResolver.apply(store, server, 100L);
        assertEquals(MemoryItem.Lifecycle.SUPERSEDED, existing.lifecycle);
        assertEquals(MemoryItem.Lifecycle.ACTIVE, server.lifecycle);
        store.add(server);
        MemoryItem weaker = MemoryItem.of(MemoryLayer.L4_EVENT, "weaker", .2, 12L);
        weaker.conflictKey = "player:tea"; weaker.sourceType = MemoryItem.SourceType.MODEL_DERIVATION;
        ConflictResolver.apply(store, weaker, 100L);
        assertEquals(MemoryItem.Lifecycle.SUPERSEDED, weaker.lifecycle);
        MemoryItem noKey = MemoryItem.of(MemoryLayer.L4_EVENT, "unrelated", .5, 12L);
        ConflictResolver.apply(store, noKey, 100L);
        assertEquals(MemoryItem.Lifecycle.ACTIVE, noKey.lifecycle);
    }

    @Test void confirmationRejectsInvalidEvidenceAndCountsOnlyDistinctClaims() throws Exception {
        MemoryStore store = new MemoryStore(Files.createTempDirectory("confirmation-rules-"), 103, "npc-a", () -> 1_000L);
        ConfirmationService service = new ConfirmationService(store, () -> 1_000L, 103, "npc-a");
        MemoryItem target = MemoryItem.of(MemoryLayer.L2_RELATION, "likes tea", .5, 900L);
        target.scopeUid = 103; target.npcId = "npc-a"; store.add(target);
        assertFalse(service.confirm(null, "x", ConfirmationService.Signal.SERVER_EVENT));
        assertFalse(service.confirm(target.id, " ", ConfirmationService.Signal.SERVER_EVENT));
        assertFalse(service.confirm(target.id, "x", null));
        assertFalse(service.confirm("missing", "x", ConfirmationService.Signal.SERVER_EVENT));
        assertFalse(service.confirm(target.id, "missing", ConfirmationService.Signal.SERVER_EVENT));
        MemoryItem serverFact = new EventWriter(store, "npc-a", () -> 1_000L)
                .recordServerEvent("server-confirm", "quest completed", .8, 0, 0, 1);
        assertTrue(service.confirm(target.id, serverFact.id, ConfirmationService.Signal.SERVER_EVENT));
        assertFalse(service.confirm(target.id, serverFact.id, ConfirmationService.Signal.SERVER_EVENT));
        MemoryItem playerFact = MemoryItem.of(MemoryLayer.L8_RAW, "user: 我喜欢茶", .4, 1_000L);
        playerFact.scopeUid = 103; playerFact.npcId = "npc-a";
        playerFact.sourceType = MemoryItem.SourceType.PLAYER_STATEMENT;
        playerFact.informationType = MemoryItem.InformationType.COGNITION; store.add(playerFact);
        assertTrue(service.confirm(target.id, playerFact.id, ConfirmationService.Signal.PLAYER_EXPLICIT_CONFIRMATION));
        MemoryItem repeated = MemoryItem.of(MemoryLayer.L8_RAW, "user: 我喜欢茶！", .4, 1_000L);
        repeated.scopeUid = 103; repeated.npcId = "npc-a";
        repeated.sourceType = MemoryItem.SourceType.PLAYER_STATEMENT; store.add(repeated);
        assertFalse(service.confirm(target.id, repeated.id, ConfirmationService.Signal.PLAYER_EXPLICIT_CONFIRMATION));
        assertFalse(service.confirm(target.id, playerFact.id, ConfirmationService.Signal.SERVER_EVENT));
        assertFalse(service.confirm(target.id, serverFact.id, ConfirmationService.Signal.PLAYER_EXPLICIT_CONFIRMATION));
        MemoryItem punctuation = MemoryItem.of(MemoryLayer.L8_RAW, "user: ！！！", .4, 1_000L);
        punctuation.scopeUid = 103; punctuation.npcId = "npc-a";
        punctuation.sourceType = MemoryItem.SourceType.PLAYER_STATEMENT; store.add(punctuation);
        assertFalse(service.confirm(target.id, punctuation.id, ConfirmationService.Signal.PLAYER_EXPLICIT_CONFIRMATION));
        target.lifecycle = MemoryItem.Lifecycle.ARCHIVED;
        assertFalse(service.confirm(target.id, serverFact.id, ConfirmationService.Signal.SERVER_EVENT));
    }

    @Test void confirmationsResetDecayClockWithoutIncreasingStrength() {
        MemoryItem daily = MemoryItem.of(MemoryLayer.L8_RAW, "daily fact", .6, 1_000L);
        double stability = daily.effectiveStabilitySec();
        double initialConfidence = daily.confidence();
        assertTrue(daily.addConfirmation("event-1", "SERVER_EVENT", "root-1", 2_000L));
        assertEquals(stability, daily.effectiveStabilitySec(), 0.0);
        assertEquals(2_000L, daily.strengthAnchorMs());
        assertTrue(daily.confidence() > initialConfidence);
        double onceConfirmedConfidence = daily.confidence();
        assertTrue(daily.addConfirmation("event-2", "SERVER_EVENT", "root-2", 3_000L));
        assertEquals(stability, daily.effectiveStabilitySec(), 0.0);
        assertEquals(3_000L, daily.strengthAnchorMs());
        assertTrue(daily.confidence() > onceConfirmedConfidence);
        assertFalse(daily.addConfirmation("event-3", "SERVER_EVENT", "root-2", 4_000L));
    }

    @Test void digestIsIdempotentAndArchivesInsteadOfDanglingEvidence() throws Exception {
        MemoryStore store = new MemoryStore(Files.createTempDirectory("digest-rules-"), 104, "npc-a", () -> 10_000L);
        SessionDigest digest = new SessionDigest(store, 10, 2, () -> 10_000L, event -> {});
        assertTrue(digest.consolidate(1, 10_000L).startsWith("no raw items for this session"));
        for (int i = 0; i < 12; i++) {
            MemoryItem raw = MemoryItem.of(MemoryLayer.L8_RAW, "raw topic " + i, .5, 1_000L + i, "topic", "the user");
            raw.scopeUid = 104; raw.npcId = "npc-a"; raw.sessionId = 2;
            raw.sourceType = MemoryItem.SourceType.PLAYER_STATEMENT; store.add(raw);
        }
        String first = digest.consolidate(2, 10_000L);
        assertTrue(first.contains("dream 1"));
        assertEquals(2, store.of(MemoryLayer.L8_RAW).stream().filter(item -> item.lifecycle == MemoryItem.Lifecycle.ARCHIVED).count());
        assertTrue(digest.consolidate(2, 10_000L).contains("skipped regeneration"));
        MemoryItem prior = MemoryItem.of(MemoryLayer.L7_SUMMARY, "existing", .5, 10_000L);
        prior.sessionId = 3; store.add(prior);
        assertTrue(digest.consolidate(3, 10_000L).contains("skipped regeneration"));
    }

    @Test void anIdenticalSummaryFromALaterSessionIsABenignNoOp() throws Exception {
        MemoryStore store = new MemoryStore(Files.createTempDirectory("digest-duplicate-"), 106, "npc-a", () -> 10_000L);
        SessionDigest digest = new SessionDigest(store, 10, 2, () -> 10_000L, event -> {});

        // Session 1 and session 2 carry the same lines, so their extractive summaries collide.
        for (long session : new long[] {1L, 2L}) {
            for (int i = 0; i < 4; i++) {
                MemoryItem raw = MemoryItem.of(MemoryLayer.L8_RAW, "same line " + i, .5, 1_000L + i, "topic");
                raw.scopeUid = 106; raw.npcId = "npc-a"; raw.sessionId = session;
                raw.sourceType = MemoryItem.SourceType.PLAYER_STATEMENT; store.add(raw);
            }
            String report = digest.consolidate(session, 10_000L);
            if (session == 1L) {
                assertTrue(report.contains("dream 1"), report);
            } else {
                assertTrue(report.startsWith("summary already present"), report);
                assertTrue(report.contains("skipped duplicate"), report);
                assertFalse(report.contains("rejected"), "a duplicate summary is not a rejection: " + report);
            }
        }
    }

    @Test void backgroundWorkerIsSingleShotAndRejectsStaleSnapshots() throws Exception {
        MemoryStore store = new MemoryStore(Files.createTempDirectory("worker-rules-"), 105, "npc-a", () -> 10L);
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        try (BackgroundMaintenanceWorker worker = new BackgroundMaintenanceWorker(store)) {
            assertThrows(IllegalArgumentException.class, () -> worker.submit("", store.stateVersion(), () -> "x"));
            assertThrows(IllegalArgumentException.class, () -> worker.submit("null-job", store.stateVersion(), null));
            long version = store.stateVersion();
            var first = worker.submit("session:1", version, () -> "done-" + calls.incrementAndGet());
            var duplicate = worker.submit("session:1", version, () -> "wrong-" + calls.incrementAndGet());
            assertSame(first, duplicate);
            assertEquals("done-1", first.join());
            store.add(MemoryItem.of(MemoryLayer.L4_EVENT, "changed", .5, 10L));
            assertEquals("stale-snapshot", worker.submit("session:2", version, () -> "must-not-run").join());
            assertThrows(java.util.concurrent.CompletionException.class,
                    () -> worker.submit("session:error", store.stateVersion(), () -> { throw new IllegalStateException("expected"); }).join());
            assertEquals(1, calls.get());
        }
    }
}

