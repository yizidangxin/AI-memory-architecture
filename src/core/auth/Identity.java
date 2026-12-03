package core.auth;

/** Server-authenticated identity and current scene; never populated from model output. */
public record Identity(int uid, String npcId, String sceneId, String serverSessionId) {
    public Identity {
        if (uid <= 0 || npcId == null || !npcId.matches("[A-Za-z0-9_-]{1,64}"))
            throw new IllegalArgumentException("invalid authenticated identity");
        sceneId = sceneId == null ? "" : sceneId;
        serverSessionId = serverSessionId == null ? "" : serverSessionId;
    }
}
