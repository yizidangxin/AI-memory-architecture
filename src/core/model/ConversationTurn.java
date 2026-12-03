package core.model;

/**
 * One conversational exchange as the integrating server wrote it.
 *
 * <p>Returned by {@code MemoryApi.recentTurns} so a prompt builder can include the last few
 * exchanges without re-reading storage. Both sides may be empty when only one was recorded.
 */
public record ConversationTurn(String userText, String assistantText) {

    public ConversationTurn {
        userText = userText == null ? "" : userText;
        assistantText = assistantText == null ? "" : assistantText;
    }

    public boolean isEmpty() {
        return userText.isBlank() && assistantText.isBlank();
    }
}