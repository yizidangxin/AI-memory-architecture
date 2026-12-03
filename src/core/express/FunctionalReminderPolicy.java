package core.express;

import java.util.List;
import java.util.Set;

/** Server-triggered reminder bypass, restricted to due promises and changed task state. */
public final class FunctionalReminderPolicy {
    public enum Trigger { PROMISE_DUE, TASK_CHANGED }
    public record Reminder(String id, Trigger trigger, String text, String triggerReason,
            boolean permissionAllowed, boolean triggered, boolean alreadyExpressed,
            long cooldownUntilMs, String lastExpressedTurnId, String subjectId) {}
    private FunctionalReminderPolicy() {}

    /** Returns at most one reminder and makes its server-supplied cause explicit in the text. */
    public static String choose(List<Reminder> reminders, long nowMs, String turnId,
            Set<String> presentOrContactable) {
        if (reminders == null) return "";
        for (Reminder reminder : reminders) {
            if (reminder == null || reminder.trigger() == null || !reminder.triggered()
                    || !reminder.permissionAllowed() || reminder.alreadyExpressed()
                    || reminder.cooldownUntilMs() > nowMs
                    || (turnId != null && turnId.equals(reminder.lastExpressedTurnId())) || blank(reminder.text())
                    || blank(reminder.triggerReason())) continue;
            if (!blank(reminder.subjectId()) && (presentOrContactable == null
                    || !presentOrContactable.contains(reminder.subjectId()))) continue;
            if (reminder.trigger() != Trigger.PROMISE_DUE && reminder.trigger() != Trigger.TASK_CHANGED) continue;
            String cause = reminder.trigger() == Trigger.PROMISE_DUE ? "你之前答应过的事现在到了时候" : "任务状态刚刚发生了变化";
            return reminder.text().trim() + "（" + cause + "：" + reminder.triggerReason().trim() + "）";
        }
        return "";
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }
}
