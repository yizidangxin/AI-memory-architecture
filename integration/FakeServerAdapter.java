package integration;

import core.model.*;
import core.store.*;
import core.rules.*;
import core.retrieve.*;
import core.candidate.*;
import core.express.*;
import core.audit.*;
import core.api.*;
import java.nio.file.Path;

/**
 * Minimal runnable demonstration of the eight adapter touch points.
 *
 * <p>Every authorization decision here is fake: the identity is constructed locally and the
 * relay policy always returns true. Replace them with the real server session before use.
 */
public final class FakeServerAdapter {
    public static void main(String[] args) throws Exception {
        Path dir = Path.of("build/fake-data");
        int uid = 10001;
        core.auth.Identity speakerIdentity = new core.auth.Identity(uid, "npc-a", "scene-1", "demo-1");
        MemoryManager mem = new MemoryManager(dir, speakerIdentity, core.auth.Clock.system(), event -> {});
        mem.load(); mem.startSession();                                    // 1 authenticated identity

        mem.recordTurn("I like lemon tea", "Noted.");                      // 2 player turn

        MemoryItem fact = mem.recordServerEvent("demo-event-1",
                "The player completed a commission in the plaza", .8,
                System.currentTimeMillis(), 0, "quest");                   // 3 server event

        core.auth.Identity recipientIdentity =
                new core.auth.Identity(uid, "npc-b", "scene-1", "demo-1");
        MemoryManager recipient = new MemoryManager(dir, recipientIdentity,
                core.auth.Clock.system(), event -> {});
        recipient.load();
        MemoryItem sharedRoot = recipient.recordServerEvent("shared-demo-event-1", fact.text, .8,
                fact.validFromMs, fact.validUntilMs, "quest");             // trusted projection into B's view

        recipient.recordSocialTransmission("relay-1", sharedRoot.id, speakerIdentity,
                recipientIdentity, (speaker, target, record) -> true,
                "Heard the commission is done", 1, 2, .8, "quest");         // 4 relay

        System.out.println(mem.contextBlock("lemon tea", 900));            // 5 pre-generation context

        MemoryItem playerEvidence = mem.recall("I like lemon tea", 1000).stream()
                .filter(item -> item.layer == MemoryLayer.L8_RAW)
                .filter(m -> m.text.contains("I like lemon tea")).findFirst().orElseThrow();

        MemoryCandidate candidate = new MemoryCandidate();
        candidate.operation = MemoryCandidate.Operation.ADD;
        candidate.type = MemoryCandidate.Type.BEHAVIOR_HINT;
        candidate.submitter = MemoryCandidate.Submitter.ONLINE_GENERATION;
        candidate.baseVersion = mem.baseVersion();
        candidate.layer = MemoryLayer.L2_RELATION;
        candidate.text = "ask whether help is needed";                     // 6 model output gated by the validator
        candidate.tags.add("interaction-habit");
        candidate.evidenceIds.add(playerEvidence.id);
        mem.submitCandidate(candidate);

        mem.deleteMemory("demo-event-1");                                  // 7 deletion request
        mem.endSession();                                                  // 8 disconnect
    }
}
