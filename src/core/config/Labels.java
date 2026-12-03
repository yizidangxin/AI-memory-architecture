package core.config;

/**
 * Neutral speaker labels for the raw-conversation layer.
 *
 * <p>The library ships no character or world content: who "the user" and "the assistant"
 * are is decided by the integrating server. Defaults are placeholders so an unconfigured
 * deployment still writes unambiguous, greppable prefixes.
 */
public final class Labels {

    private Labels() {
    }

    /** Speaker name for the user side, without the separator. */
    public static String userLabel() {
        return MemoryConfig.text("label.userSpeaker", "user");
    }

    /** Speaker name for the assistant side, without the separator. */
    public static String assistantLabel() {
        return MemoryConfig.text("label.assistantSpeaker", "assistant");
    }

    /** Prefix written in front of a player utterance in the raw layer. */
    public static String userPrefix() {
        return userLabel() + ": ";
    }

    /** Prefix written in front of a generated reply in the raw layer. */
    public static String assistantPrefix() {
        return assistantLabel() + ": ";
    }

    /** Placeholder subject used when a growth reflection has no tagged subject. */
    public static String subjectFallback() {
        return MemoryConfig.text("label.subjectFallback", "user");
    }

    /**
     * Removes a leading {@code "<speaker>: "} or {@code "<speaker>："} prefix.
     * Returns the input unchanged when it carries no matching prefix.
     */
    public static String stripUserPrefix(String text) {
        return strip(text, userLabel());
    }

    /** Removes the assistant prefix, mirroring {@link #stripUserPrefix}. */
    public static String stripAssistantPrefix(String text) {
        return strip(text, assistantLabel());
    }

    private static String strip(String text, String speaker) {
        if (text == null || speaker == null || speaker.isBlank()) return text == null ? "" : text;
        String trimmed = text.stripLeading();
        if (!trimmed.regionMatches(true, 0, speaker, 0, speaker.length())) return text;
        String rest = trimmed.substring(speaker.length());
        rest = rest.stripLeading();
        if (!rest.isEmpty() && (rest.charAt(0) == ':' || rest.charAt(0) == '：')) {
            return rest.substring(1).stripLeading();
        }
        return text;
    }
}
