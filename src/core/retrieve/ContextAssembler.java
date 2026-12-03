package core.retrieve;

import core.model.*;
import core.store.*;
import core.rules.*;
import core.retrieve.*;
import core.candidate.*;
import core.express.*;
import core.audit.*;
import core.api.*;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Read-only context budgeting and rendering. Lower priority number reserves budget first. */
public final class ContextAssembler {
    public record Section(String title, String body, int priority) {}
    private ContextAssembler() {}

    public static String render(List<Section> sections, int budgetChars) {
        List<Section> byPriority = new ArrayList<>(sections);
        byPriority.sort(Comparator.comparingInt(Section::priority));
        Set<String> admitted = new HashSet<>();
        int used = 0;
        for (Section section : byPriority) {
            if (section.body() == null || section.body().isEmpty()) continue;
            int cost = section.title().length() + section.body().length() + 1;
            if (used + cost <= budgetChars) { used += cost; admitted.add(section.title()); }
        }
        StringBuilder out = new StringBuilder();
        for (Section section : sections) if (admitted.contains(section.title())) {
            if (!out.isEmpty()) out.append('\n');
            out.append(section.title()).append(section.body());
        }
        return out.toString().trim();
    }
}
