package core.retrieve;

import core.audit.AuditSink;
import core.audit.MemoryObservability;
import core.auth.Identity;
import core.auth.VisibilityPolicy;
import core.express.ExpressionPolicy;
import core.express.ExpressionSelector;
import core.express.FunctionalReminderPolicy;
import core.express.ThoughtPool;
import core.model.MemoryItem;
import core.model.MemoryLayer;
import core.rules.MemoryTuning;
import core.store.MemoryStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Read-only memory selection and prompt-section assembly. */
public final class ContextComposer {
    private final MemoryStore store;
    private final ThoughtPool thoughts;
    private final int uid;
    private final String npcId;
    private final core.audit.AuditSink auditSink;
    private final core.auth.VisibilityPolicy visibilityPolicy;
    private final core.auth.Identity identity;

    public ContextComposer(MemoryStore store, ThoughtPool thoughts, int uid, String npcId) {
        this(store, thoughts, uid, npcId, null);
    }
    public ContextComposer(MemoryStore store, ThoughtPool thoughts, int uid, String npcId, core.audit.AuditSink auditSink) {
        this(store, thoughts, uid, npcId, auditSink, null, null);
    }
    public ContextComposer(MemoryStore store, ThoughtPool thoughts, int uid, String npcId, core.audit.AuditSink auditSink,
            core.auth.VisibilityPolicy visibilityPolicy, core.auth.Identity identity) {
        this.store = store; this.thoughts = thoughts; this.uid = uid; this.npcId = npcId;
        this.auditSink = auditSink;
        this.visibilityPolicy = visibilityPolicy; this.identity = identity;
    }

    public String assemble(String query, int maxChars, long now) {
        return assemble(query, maxChars, now, Long.toString(now));
    }

    public String assemble(String query, int maxChars, long now, String turnId) {
        return assemble(query, maxChars, now, turnId, List.of(), java.util.Set.of());
    }

    /** Server-state-aware overload for the two narrowly scoped functional reminder triggers. */
    public String assemble(String query, int maxChars, long now, String turnId,
            List<core.express.FunctionalReminderPolicy.Reminder> reminders,
            java.util.Set<String> presentOrContactable) {
        String q = query == null ? "" : query;
        int budget = Math.max(200, maxChars);
        java.util.Set<String> visibleFields = visibleFields();
        List<ContextAssembler.Section> sections = new ArrayList<>();
        sections.add(section("【底线】", current(store.of(MemoryLayer.L0_CONSTRAINT), now, visibleFields), 999, MemoryTuning.CAP_L0, 0));
        sections.add(section("【此刻】", latest(current(store.of(MemoryLayer.L5_EMOTION), now, visibleFields), 1), 1, MemoryTuning.CAP_L5, 5));
        List<MemoryItem> world = MemoryRetriever.topK(current(store.of(MemoryLayer.L1_WORLD), now, visibleFields), q, 1, now);
        if (world.isEmpty()) world = head(current(store.of(MemoryLayer.L1_WORLD), now, visibleFields), 1);
        sections.add(section("【世界】", world, 1, MemoryTuning.CAP_L1, 7));
        sections.add(section("【关系】", MemoryRetriever.topK(current(store.of(MemoryLayer.L2_RELATION), now, visibleFields), q, 3, now), 3, MemoryTuning.CAP_L2, 1));
        sections.add(section("【记得的事】", MemoryRetriever.topK(current(store.of(MemoryLayer.L4_EVENT), now, visibleFields), q, 4, now), 4, MemoryTuning.CAP_L4, 2));
        List<MemoryItem> summaries = MemoryRetriever.topK(current(store.of(MemoryLayer.L7_SUMMARY), now, visibleFields), q, 2, now);
        if (summaries.isEmpty()) summaries = latest(current(store.of(MemoryLayer.L7_SUMMARY), now, visibleFields), 2);
        sections.add(section("【从前】", summaries, 2, MemoryTuning.CAP_L7, 6));
        sections.add(section("【刚才】", latest(current(store.of(MemoryLayer.L8_RAW), now, visibleFields), 4), 4, MemoryTuning.CAP_L8, 3));
        String reminder = core.express.FunctionalReminderPolicy.choose(reminders, now, turnId, presentOrContactable);
        thoughts.tick(now);
        List<MemoryItem> expression = new ArrayList<>();
        if (reminder.isBlank()) {
            List<MemoryItem> candidates = thoughts.pendingCandidates(now, MemoryTuning.THOUGHT_SURFACE_THRESHOLD, turnId);
            candidates.removeIf(item -> !core.express.ExpressionPolicy.eligible(item, now, turnId,
                    presentOrContactable,
                    java.util.Set.of(MemoryItem.ExpressionKind.THOUGHT, MemoryItem.ExpressionKind.DREAM),
                    visible(item, visibleFields)));
            List<MemoryItem> ranked = core.express.ExpressionSelector.rank(candidates, q, sceneText(),
                    reminderContext(reminders), now);
            expression = head(ranked, 1);
        }
        if (!reminder.isBlank()) sections.add(new ContextAssembler.Section("【当前提醒】", reminder, 4));
        else sections.add(section("【主观念头或梦境，仅作模糊灵感】", expression, 1, MemoryTuning.CAP_L6, 4));
        String rendered = ContextAssembler.render(sections, budget);
        if (!expression.isEmpty() && rendered.contains(expression.get(0).text))
            thoughts.markExpressed(expression.get(0), now, turnId);
        return rendered;
    }

    /** Current scene text (L3) supplies the scene-relevance dimension for expression ranking. */
    private String sceneText() {
        StringBuilder out = new StringBuilder();
        for (MemoryItem item : store.of(MemoryLayer.L3_SCENE)) {
            if (item.text == null || item.text.isBlank()) continue;
            if (!out.isEmpty()) out.append(' ');
            out.append(item.text);
        }
        return out.toString();
    }

    /** Server-supplied promise/task state supplies the task-relevance dimension. */
    private static String reminderContext(List<core.express.FunctionalReminderPolicy.Reminder> reminders) {
        if (reminders == null || reminders.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        for (core.express.FunctionalReminderPolicy.Reminder reminder : reminders) {
            if (reminder == null) continue;
            if (reminder.text() != null && !reminder.text().isBlank()) {
                if (!out.isEmpty()) out.append(' ');
                out.append(reminder.text());
            }
            if (reminder.triggerReason() != null && !reminder.triggerReason().isBlank()) {
                if (!out.isEmpty()) out.append(' ');
                out.append(reminder.triggerReason());
            }
        }
        return out.toString();
    }

    private ContextAssembler.Section section(String title, List<MemoryItem> items, int count, int cap, int priority) {
        return new ContextAssembler.Section(title, join(items, count, cap), priority);
    }
    private java.util.Set<String> visibleFields() {
        if (visibilityPolicy == null) return java.util.Set.of("text", "type", "time", "tags");
        Identity target = new Identity(uid, npcId, identity == null ? "" : identity.sceneId(),
                identity == null ? "" : identity.serverSessionId());
        java.util.Set<String> fields = visibilityPolicy.visibleFields(identity, target);
        return fields == null ? java.util.Set.of() : fields;
    }
    private boolean visible(MemoryItem item, java.util.Set<String> fields) {
        return fields.contains("text") && (visibilityPolicy == null || visibilityPolicy.canSee(identity, item));
    }
    private List<MemoryItem> current(List<MemoryItem> items, long now, java.util.Set<String> fields) {
        List<MemoryItem> out = new ArrayList<>();
        for (MemoryItem item : items) if (MemoryRetriever.eligibleForPrompt(item, now, uid, npcId)
                && visible(item, fields)) out.add(item);
        if (out.size() != items.size()) MemoryObservability.emit(auditSink, MemoryObservability.Kind.FILTER,
                uid + ":" + npcId, "", "current-eligibility", 0, items.size(), items.size() - out.size(), 0, 0, "memory");
        return out;
    }
    private static List<MemoryItem> head(List<MemoryItem> items, int count) {
        return items.size() <= count ? items : new ArrayList<>(items.subList(0, count));
    }
    private static List<MemoryItem> latest(List<MemoryItem> items, int count) {
        List<MemoryItem> sorted = new ArrayList<>(items);
        sorted.sort((a,b) -> Long.compare(b.createdMs, a.createdMs));
        List<MemoryItem> out = new ArrayList<>();
        for (int i=0; i<sorted.size() && i<count; i++) out.add(sorted.get(i));
        Collections.reverse(out); return out;
    }
    private static String join(List<MemoryItem> items, int limit, int cap) {
        StringBuilder out = new StringBuilder(); int count=0;
        for (MemoryItem item : items) {
            if (count >= limit) break;
            String text = item.text == null ? "" : item.text.trim(); if (text.isEmpty()) continue;
            if (!out.isEmpty()) out.append(" / ");
            if (out.length()+text.length()>cap) { int room=cap-out.length(); if(room>=4) out.append(text,0,room-1).append('…'); break; }
            out.append(text); count++;
        }
        return out.toString();
    }
}
