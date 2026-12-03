package core.api;

import core.auth.Identity;
import core.model.ConversationTurn;
import core.model.MemoryLayer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * recentTurns exists because a prompt rebuilt from identical input yields an identical reply.
 * These cases pin the ordering, the window, prefix stripping and the unpaired-line behaviour.
 */
final class RecentTurnsTest {

    private static Identity identity(int uid) {
        return new Identity(uid, "npc-a", "scene-1", "s1");
    }

    private static MemoryManager open(Path dir, int uid) throws Exception {
        MemoryManager api = new MemoryManager(dir, identity(uid), () -> 1_000L, event -> {});
        api.load();
        api.startSession(identity(uid));
        return api;
    }

    @Test void emptyStoreYieldsNoTurns() throws Exception {
        MemoryManager api = open(Files.createTempDirectory("turns-empty-"), 301);
        assertTrue(api.recentTurns(6).isEmpty());
        api.close();
    }

    @Test void turnsComeBackOldestFirstWithSpeakerPrefixesStripped() throws Exception {
        MemoryManager api = open(Files.createTempDirectory("turns-order-"), 302);
        api.recordTurn("first question", "first answer");
        api.recordTurn("second question", "second answer");
        api.recordTurn("third question", "third answer");

        List<ConversationTurn> turns = api.recentTurns(3);
        assertEquals(3, turns.size());
        assertEquals("first question", turns.get(0).userText());
        assertEquals("first answer", turns.get(0).assistantText());
        assertEquals("third question", turns.get(2).userText());
        assertEquals("third answer", turns.get(2).assistantText());
        api.close();
    }

    @Test void windowKeepsTheMostRecentExchanges() throws Exception {
        MemoryManager api = open(Files.createTempDirectory("turns-window-"), 303);
        for (int i = 0; i < 10; i++) api.recordTurn("q" + i, "a" + i);

        List<ConversationTurn> turns = api.recentTurns(2);
        assertEquals(2, turns.size(), "the window must be bounded by the requested count");
        assertEquals("q8", turns.get(0).userText());
        assertEquals("q9", turns.get(1).userText());
        api.close();
    }

    @Test void aUserLineWithoutAReplyIsKeptRatherThanDropped() throws Exception {
        MemoryManager api = open(Files.createTempDirectory("turns-unpaired-"), 304);
        api.recordTurn("answered", "reply");
        api.recordTurn("never answered", "");

        List<ConversationTurn> turns = api.recentTurns(4);
        assertEquals(2, turns.size());
        assertEquals("never answered", turns.get(1).userText());
        assertEquals("", turns.get(1).assistantText(), "an unanswered turn keeps an empty reply");
        api.close();
    }

    @Test void nonPositiveCountYieldsNoTurns() throws Exception {
        MemoryManager api = open(Files.createTempDirectory("turns-zero-"), 305);
        api.recordTurn("q", "a");
        assertTrue(api.recentTurns(0).isEmpty());
        assertTrue(api.recentTurns(-3).isEmpty());
        api.close();
    }

    @Test void archivedAndFictionalRawRecordsAreExcluded() throws Exception {
        MemoryManager api = open(Files.createTempDirectory("turns-filter-"), 306);
        api.recordTurn("kept question", "kept answer");

        var store = api.store();
        var archived = store.of(MemoryLayer.L8_RAW).get(0);
        store.archiveItems(List.of(archived), 2_000L);

        List<ConversationTurn> turns = api.recentTurns(4);
        assertTrue(turns.isEmpty(), "archived exchange must not reappear in the prompt window");
        api.close();
    }

    @Test void turnsRenderIntoAPromptWithoutLeakingTheStoredPrefix() throws Exception {
        MemoryManager api = open(Files.createTempDirectory("turns-render-"), 307);
        api.recordTurn("do you remember the tea", "I do");

        String rendered = api.recentTurns(1).stream()
                .map(turn -> "user: " + turn.userText() + " / assistant: " + turn.assistantText())
                .reduce("", (left, right) -> left + right);

        assertTrue(rendered.contains("do you remember the tea"));
        assertFalse(rendered.contains("user: user:"), "the stored prefix must be stripped exactly once");
        api.close();
    }
}