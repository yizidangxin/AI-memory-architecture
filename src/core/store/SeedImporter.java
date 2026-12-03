package core.store;

import core.model.*;
import core.store.*;
import core.rules.*;
import core.retrieve.*;
import core.candidate.*;
import core.express.*;
import core.audit.*;
import core.api.*;
import core.auth.Clock;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Idempotent seed import, isolated from online memory operations. */
public final class SeedImporter {
    /**
     * Optional tag dictionary: a comma-separated list of domain terms used to pre-tag raw
     * utterances. Empty by default so the library carries no world content of its own.
     */
    private static final String[] TAGS = core.config.MemoryConfig.list("tag.dictionary");

    private final MemoryStore store;
    private final Clock clock;
    public SeedImporter(MemoryStore store) { this(store, Clock.system()); }
    public SeedImporter(MemoryStore store, Clock clock) { this.store = store; this.clock = clock; }

    public static void tagByDictionary(MemoryItem item, String text) {
        if (text == null) return;
        for (String tag : TAGS) if (text.contains(tag)) item.tags.add(tag);
    }

    public int importFile(Path file) throws IOException {
        if (file == null || !Files.exists(file)) return 0;
        JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        int count = 0;
        if (root.has("constraints")) for (var value : root.getAsJsonArray("constraints"))
            count += add(MemoryLayer.L0_CONSTRAINT, value.getAsString(), 1.0);
        if (root.has("world")) for (var value : root.getAsJsonArray("world"))
            count += add(MemoryLayer.L1_WORLD, value.getAsString(), 0.95);
        return count;
    }
    private int add(MemoryLayer layer, String text, double importance) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty() || store.of(layer).stream().anyMatch(m -> t.equals(m.text))) return 0;
        MemoryItem item = MemoryItem.of(layer, t, importance, clock.nowMs());
        item.pinned = true;
        if (layer == MemoryLayer.L1_WORLD) for (String tag : TAGS) if (t.contains(tag)) item.tags.add(tag);
        store.add(item); return 1;
    }
}
