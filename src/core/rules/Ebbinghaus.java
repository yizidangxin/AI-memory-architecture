package core.rules;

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
import java.util.List;

/**
 * 艾宾浩斯曲线的可选工程实现；当前默认只用于 L8 日衰减记录。
 *
 * <p>模型：留存率 R(t) = e^(-t / S)，S 为稳定度（秒）。
 * <ul>
 *   <li>S 越大，遗忘越慢；只从可追溯的独立确认事件派生，不保存单一强度分数</li>
 *   <li>按需计算：只在检索/整理时求值，不维护后台定时器</li>
 *   <li>复习排期用「下次自然遗忘到 0.5 的时刻」表示：t½ = S · ln2</li>
 * </ul>
 *
 * <p>注意：原「闲置淡忘」（会话结束对未访问记忆乘 0.92）已删除——它与指数衰减
 * 构成第二套时间惩罚，且效果已被 R(t) 覆盖。
 */
public final class Ebbinghaus {

    private Ebbinghaus() {
    }

    /** 半衰期（秒）：留存率降到 0.5 所需时间。 */
    public static double halfLife(MemoryItem m) {
        return Math.max(1.0, m.effectiveStabilitySec()) * Math.log(2);
    }

    /** 距离"自然遗忘到阈值"还有多久（秒）。已低于阈值返回 0。 */
    public static double timeUntil(MemoryItem m, double threshold, long nowMs) {
        if (m.pinned || !m.layer.decays || m.strengthPolicy != MemoryItem.StrengthPolicy.DAILY_DECAY)
            return Double.POSITIVE_INFINITY;
        double now = nowMs;
        double r = m.retention(nowMs);
        if (r <= threshold) return 0;
        // R = e^(-t/S) = threshold  →  t = -S·ln(threshold)
        double tTarget = -m.effectiveStabilitySec() * Math.log(threshold);
        double elapsed = Math.max(0, (now - m.strengthAnchorMs()) / 1000.0);
        return Math.max(0, tTarget - elapsed);
    }

    /** 按留存率排序（高分在前）。 */
    public static List<MemoryItem> sortByRetention(List<MemoryItem> items, long nowMs) {
        List<MemoryItem> copy = new ArrayList<>(items);
        copy.sort(Comparator.comparingDouble((MemoryItem m) -> m.retention(nowMs)).reversed());
        return copy;
    }

    /** 返回低于阈值的记忆（可被清理的对象）。 */
    public static List<MemoryItem> expired(List<MemoryItem> items, long nowMs, double threshold) {
        List<MemoryItem> out = new ArrayList<>();
        for (MemoryItem m : items) {
            if (m.isExpired(nowMs, threshold)) out.add(m);
        }
        return out;
    }
}
