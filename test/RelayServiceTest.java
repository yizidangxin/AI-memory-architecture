import core.auth.Identity;
import core.auth.RelayPolicy;
import core.model.MemoryItem;
import core.model.MemoryLayer;
import core.relay.RelayService;
import core.store.EventWriter;
import core.store.MemoryStore;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * RelayService is the only gate between an authenticated speaker/recipient pair and a stored
 * relay record, so every rejection branch is asserted here rather than left to score coverage.
 */
final class RelayServiceTest {
    private static final int UID = 201;

    @Test void relaysOnlyWhenTheAuthenticatedRecipientOwnsThePartition() throws Exception {
        MemoryStore store = new MemoryStore(Files.createTempDirectory("relay-auth-"), UID, "npc-b", () -> 100L);
        EventWriter writer = new EventWriter(store, "npc-b", () -> 100L);
        RelayService service = new RelayService(store, writer, UID, "npc-b");
        RelayPolicy allowAll = (speaker, recipient, record) -> true;

        MemoryItem root = seedRoot(store, writer);

        Identity recipient = new Identity(UID, "npc-b", "scene-1", "s1");
        Identity speaker = new Identity(UID, "npc-a", "scene-1", "s1");
        Identity otherPartition = new Identity(UID, "npc-c", "scene-1", "s1");
        Identity otherUid = new Identity(UID + 1, "npc-b", "scene-1", "s1");

        assertNotNull(service.relay("relay-ok", root.id, recipient, speaker, recipient, allowAll,
                "heard about the commission", 1, 3, .8, 1L));

        assertNull(service.relay("no-recipient", root.id, null, speaker, recipient, allowAll,
                "x", 1, 3, .8, 1L), "missing authenticated recipient must be rejected");
        assertNull(service.relay("no-speaker", root.id, recipient, null, recipient, allowAll,
                "x", 1, 3, .8, 1L), "missing speaker must be rejected");
        assertNull(service.relay("no-policy", root.id, recipient, speaker, recipient, null,
                "x", 1, 3, .8, 1L), "missing relay policy must be rejected");
        assertNull(service.relay("wrong-uid", root.id, otherUid, speaker, otherUid, allowAll,
                "x", 1, 3, .8, 1L), "recipient in another uid partition must be rejected");
        assertNull(service.relay("wrong-npc", root.id, otherPartition, speaker, otherPartition, allowAll,
                "x", 1, 3, .8, 1L), "recipient in another npc partition must be rejected");
        assertNull(service.relay("mismatch", root.id, recipient, speaker, speaker, allowAll,
                "x", 1, 3, .8, 1L), "recipient identity must equal the authenticated identity");
        assertNull(service.relay("missing-root", "no-such-id", recipient, speaker, recipient, allowAll,
                "x", 1, 3, .8, 1L), "unknown root evidence must be rejected");
    }

    @Test void relaysOnlyWhenTheServerPolicyAuthorizesThePair() throws Exception {
        MemoryStore store = new MemoryStore(Files.createTempDirectory("relay-policy-"), UID, "npc-b", () -> 100L);
        EventWriter writer = new EventWriter(store, "npc-b", () -> 100L);
        RelayService service = new RelayService(store, writer, UID, "npc-b");
        MemoryItem root = seedRoot(store, writer);

        Identity recipient = new Identity(UID, "npc-b", "scene-1", "s1");
        Identity speaker = new Identity(UID, "npc-a", "scene-1", "s1");

        RelayPolicy deny = (from, to, record) -> false;
        assertNull(service.relay("denied", root.id, recipient, speaker, recipient, deny,
                "x", 1, 3, .8, 1L), "a policy returning false must block the relay");

        assertNull(service.relay("fiction-root", fictionRoot(store).id, recipient, speaker, recipient,
                (from, to, record) -> true, "x", 1, 3, .8, 1L),
                "fiction cannot be relayed even when the policy allows it");
    }

    private static MemoryItem seedRoot(MemoryStore store, EventWriter writer) {
        MemoryItem root = writer.recordServerEvent("root-event", "the commission is done", .9, 0, 0, 1, "quest");
        assertNotNull(root);
        return root;
    }

    private static MemoryItem fictionRoot(MemoryStore store) {
        MemoryItem fiction = MemoryItem.of(MemoryLayer.L4_EVENT, "a dream, not a fact", .5, 100L);
        fiction.informationType = MemoryItem.InformationType.FICTION;
        fiction.fictional = true;
        store.add(fiction);
        return fiction;
    }
}
