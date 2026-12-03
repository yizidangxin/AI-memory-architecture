package core.store;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.TypeAdapter;
import com.google.gson.TypeAdapterFactory;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import core.model.MemoryItem;
import java.io.IOException;

/** Omits only constructor-default fields from persisted records; Gson restores those defaults on read. */
final class MemoryItemJsonAdapterFactory implements TypeAdapterFactory {
    @Override @SuppressWarnings("unchecked") public <T> TypeAdapter<T> create(Gson gson, TypeToken<T> type) {
        if (type.getRawType() != MemoryItem.class) return null;
        TypeAdapter<MemoryItem> delegate = (TypeAdapter<MemoryItem>) (TypeAdapter<?>)
                gson.getDelegateAdapter(this, TypeToken.get(MemoryItem.class));
        TypeAdapter<MemoryItem> compact = new TypeAdapter<MemoryItem>() {
            @Override public void write(JsonWriter out, MemoryItem item) throws IOException {
                if (item == null) { out.nullValue(); return; }
                JsonObject json = delegate.toJsonTree(item).getAsJsonObject();
                omitDefaults(json);
                out.jsonValue(json.toString());
            }
            @Override public MemoryItem read(JsonReader in) throws IOException { return delegate.read(in); }
        }.nullSafe();
        return (TypeAdapter<T>) compact;
    }

    private static void omitDefaults(JsonObject json) {
        omitText(json, "npcId", ""); omitText(json, "speakerNpcId", ""); omitText(json, "recipientNpcId", "");
        omitText(json, "rootEvidenceId", ""); omitText(json, "conflictKey", "");
        omitText(json, "informationType", "COGNITION"); omitText(json, "expressionKind", "NONE");
        omitText(json, "sourceType", "PLAYER_STATEMENT"); omitText(json, "lifecycle", "ACTIVE");
        omitText(json, "strengthPolicy", "LIFECYCLE"); omitText(json, "hintStatus", "NONE");
        omitNumber(json, "sourceConfidence", -1); omitNumber(json, "sourceGrowthVersion", 0);
        omitNumber(json, "validFromMs", 0); omitNumber(json, "validUntilMs", 0); omitNumber(json, "expiresAtMs", 0);
        omitNumber(json, "archivedAtMs", 0); omitNumber(json, "surfacedMs", 0); omitNumber(json, "accessCount", 0);
        omitNumber(json, "sessionId", 0); omitNumber(json, "urge", 0); omitNumber(json, "propagationHops", 0);
        omitFalse(json, "conflictPending"); omitFalse(json, "fictional"); omitFalse(json, "needsReview");
        omitFalse(json, "surfaced"); omitFalse(json, "pinned");
        omitEmptyArray(json, "evidenceIds"); omitEmptyArray(json, "confirmations"); omitEmptyArray(json, "tags");
        omitText(json, "activationRuleId", ""); omitText(json, "lastExpressedTurnId", "");
        omitText(json, "expressionTargetId", ""); omitNumber(json, "cooldownUntilMs", 0);
    }
    private static void omitText(JsonObject json, String key, String expected) {
        JsonElement value = json.get(key);
        if (value != null && value.isJsonPrimitive() && expected.equals(value.getAsString())) json.remove(key);
    }
    private static void omitNumber(JsonObject json, String key, double expected) {
        JsonElement value = json.get(key);
        if (value != null && value.isJsonPrimitive() && value.getAsDouble() == expected) json.remove(key);
    }
    private static void omitFalse(JsonObject json, String key) {
        JsonElement value = json.get(key);
        if (value != null && value.isJsonPrimitive() && !value.getAsBoolean()) json.remove(key);
    }
    private static void omitEmptyArray(JsonObject json, String key) {
        JsonElement value = json.get(key);
        if (value != null && value.isJsonArray() && value.getAsJsonArray().isEmpty()) json.remove(key);
    }
}
