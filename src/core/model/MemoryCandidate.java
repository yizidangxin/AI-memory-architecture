package core.model;

import core.model.*;
import core.store.*;
import core.rules.*;
import core.retrieve.*;
import core.candidate.*;
import core.express.*;
import core.audit.*;
import core.api.*;
import java.util.ArrayList;
import java.util.List;

/** Untrusted common envelope used by online extraction and background proposals. */
public final class MemoryCandidate {
    public enum Operation { ADD, UPDATE, INVALIDATE, NOOP }
    public enum Type { MEMORY, GROWTH, BEHAVIOR_HINT, THOUGHT, DREAM, RELAY }
    public enum Submitter { ONLINE_GENERATION, BACKGROUND, SERVER_INTEGRATION }
    public int schemaVersion = 1;
    public Operation operation;
    public Type type;
    public Submitter submitter;
    public long baseVersion;
    public long sessionId;
    public String targetId = "";
    public String conflictKey = "";
    public MemoryLayer layer;
    public String text = "";
    public double importance;
    /** Set only by trusted integration/background adapters when an unsupported thought is fictional. */
    public boolean fictional;
    public MemoryItem.SourceType sourceType = MemoryItem.SourceType.MODEL_DERIVATION;
    public MemoryItem.InformationType informationType = MemoryItem.InformationType.COGNITION;
    public String sourceId = "";
    public String rootEvidenceId = "";
    public String speakerNpcId = "";
    public String recipientNpcId = "";
    public int hopCount;
    public int maxHops;
    public double sourceConfidence = -1.0;
    public long validFromMs;
    public long validUntilMs;
    public List<String> tags = new ArrayList<>();
    public List<String> evidenceIds = new ArrayList<>();
}
