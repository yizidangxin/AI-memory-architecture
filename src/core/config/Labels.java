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
}
