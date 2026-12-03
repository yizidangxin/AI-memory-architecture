package core.api;

import core.model.*;
import core.store.*;
import core.rules.*;
import core.retrieve.*;
import core.candidate.*;
import core.express.*;
import core.audit.*;
import core.api.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 记忆库本地自测（改造版）。
 *
 * <p>覆盖：种子导入、会话生命周期、多轮记录、检索注入（相关性门槛）、遗忘衰减、
 * 念头升温与释放、会话整理（不再自动提升 L4、做梦带「梦」标签、情绪残影）、
 * 持久化往返、即时写入白名单、检索不强化 / 显式确认才强化。
 */
public final class MemoryTest {

    private static int pass = 0;
    private static int fail = 0;

    private static void check(String name, boolean ok, String detail) {
        if (ok) {
            pass++;
            System.out.println("  [PASS] " + name + (detail == null ? "" : " —— " + detail));
        } else {
            fail++;
            System.out.println("  [FAIL] " + name + (detail == null ? "" : " —— " + detail));
        }
    }

    private static MemoryItem submitMemory(MemoryManager manager, MemoryLayer layer, String text,
            double importance, String evidenceText, String... tags) {
        manager.recordTurn(evidenceText, "");
        MemoryItem evidence = manager.store().of(MemoryLayer.L8_RAW).stream()
                .filter(item -> item.text.contains(evidenceText)).reduce((a, b) -> b).orElseThrow();
        MemoryCandidate candidate = new MemoryCandidate();
        candidate.operation = MemoryCandidate.Operation.ADD; candidate.type = MemoryCandidate.Type.MEMORY;
        candidate.submitter = MemoryCandidate.Submitter.ONLINE_GENERATION;
        candidate.baseVersion = manager.store().stateVersion(); candidate.layer = layer;
        candidate.text = text; candidate.importance = importance; candidate.tags.addAll(List.of(tags));
        candidate.evidenceIds.add(evidence.id);
        if (!manager.submitCandidate(candidate).accepted()) throw new AssertionError("candidate rejected: " + text);
        return manager.store().of(layer).stream().filter(item -> text.equals(item.text)).reduce((a, b) -> b).orElseThrow();
    }

    private static boolean submitMemoryDuplicateRejected(MemoryManager manager, MemoryItem existing) {
        MemoryCandidate duplicate = new MemoryCandidate();
        duplicate.operation = MemoryCandidate.Operation.ADD; duplicate.type = MemoryCandidate.Type.MEMORY;
        duplicate.submitter = MemoryCandidate.Submitter.ONLINE_GENERATION;
        duplicate.baseVersion = manager.store().stateVersion(); duplicate.layer = existing.layer;
        duplicate.text = existing.text; duplicate.importance = existing.importance;
        duplicate.evidenceIds.addAll(existing.evidenceIds);
        return !manager.submitCandidate(duplicate).accepted();
    }

    public static void main(String[] args) throws Exception {
        System.out.println("========== 记忆库自测（改造版） ==========");
        Path base = Path.of(args.length > 0 ? args[0] : "build/testdata");
        Files.createDirectories(base);
        // 每次从干净目录开始
        try (var s = Files.list(base)) {
            for (Path p : s.toList()) Files.deleteIfExists(p);
        }

        Path seed = Path.of("data/seed.example.json");

        // ---------- 1. 种子导入 ----------
        System.out.println("\n[1] 种子导入");
        MemoryManager mem = new MemoryManager(base, 10004);
        mem.load();
        int seeded = mem.seed(seed);
        check("导入 L0/L1", seeded >= 10, "新增 " + seeded + " 条");
        int l0 = mem.store().of(MemoryLayer.L0_CONSTRAINT).size();
        int l1 = mem.store().of(MemoryLayer.L1_WORLD).size();
        check("L0 约束数量", l0 >= 5, "L0=" + l0);
        check("L1 世界数量", l1 >= 8, "L1=" + l1);
        check("种子幂等", mem.seed(seed) == 0, "二次导入新增 0");

        // ---------- 2. 会话与多轮 ----------
        System.out.println("\n[2] 会话与多轮记录");
        mem.startSession();
        mem.setScene("scene:3|level:60|coords:1024,2048");
        mem.setEmotion("calm", 0.6);
        mem.recordTurn("hello there", "busy watching the rain, speak quickly.");
        mem.recordTurn("do you like tea", "tea, yes, especially the floral kind.");
        mem.recordTurn("is the rain nice", "the rain is nice, do not laugh.");
        check("L8 原文条数", mem.store().of(MemoryLayer.L8_RAW).size() == 6,
                "共 " + mem.store().of(MemoryLayer.L8_RAW).size() + " 条（3 轮×2）");

        // ---------- 3. 检索与注入 ----------
        System.out.println("\n[3] 检索与 prompt 注入");
        String ctx = mem.contextBlock("do you still remember the tea we discussed", 900);
        System.out.println("  --- contextBlock ---");
        for (String line : ctx.split("\n")) System.out.println("  | " + line);
        System.out.println("  --------------------");
        check("包含底线", ctx.contains("【底线】"), null);
        check("包含世界设定", ctx.contains("【世界】"), null);
        check("包含刚才对话", ctx.contains("【刚才】"), null);
        check("命中主题词", ctx.contains("tea"), null);
        check("字数受控", ctx.length() <= 900, "长度 " + ctx.length());

        List<MemoryItem> hits = mem.recall("capital authority", 3);
        check("检索返回结果", !hits.isEmpty(), "命中 " + hits.size() + " 条");
        boolean operaHit = hits.stream().anyMatch(m -> m.text.contains("capital") || m.text.contains("authority"));
        check("检索相关性", operaHit, hits.isEmpty() ? "无结果" : hits.get(0).text);
        List<MemoryItem> noise = mem.recall("zzqxv", 3);
        check("无关查询不召回（最小相关度门槛）", noise.isEmpty(), "命中 " + noise.size() + " 条");

        // ---------- 4. 遗忘曲线 ----------
        System.out.println("\n[4] 艾宾浩斯遗忘");
        MemoryItem ev = MemoryItem.of(MemoryLayer.L8_RAW, "the user first arrived at the plaza", 0.8, "world", "first-meeting");
        mem.store().add(ev);
        double r0 = ev.retention(System.currentTimeMillis());
        check("新建记忆留存≈1", r0 > 0.9, String.format("R=%.3f", r0));

        // 人为把最后访问时间拨到 30 天前（L4 现 S0≈18.2 天，30 天后 R≈0.19）
        ev.occurredAtMs = System.currentTimeMillis() - 30L * 24 * 3600 * 1000;
        double r30 = ev.retention(System.currentTimeMillis());
        check("30 天后显著衰减", r30 < r0 && r30 < 0.8,
                String.format("R=%.4f  (S=%.0fs, 半衰期=%.1f天)",
                        r30, ev.effectiveStabilitySec(), ev.effectiveStabilitySec() * Math.log(2) / 86400));

        // 固定层永不衰减
        MemoryItem c0 = mem.store().of(MemoryLayer.L0_CONSTRAINT).get(0);
        check("L0 不衰减", c0.retention(System.currentTimeMillis()) == 1.0, "R=1.0");

        // ---------- 5. 念头池（欲言又止） ----------
        System.out.println("\n[5] 念头池升温");
        MemoryItem th = mem.addThought("wonder whether the trip was tiring", 0.3, "the user");
        check("念头已创建", th != null && th.layer == MemoryLayer.L6_THOUGHT, th == null ? null : th.text);
        double u0 = th.urge;
        th.urgeUpdatedMs = System.currentTimeMillis() - 60 * 60 * 1000;
        mem.tickThoughts();   // 只升温，不释放
        check("时间推移让 urge 上升", th.urge > u0,
                String.format("urge %.4f → %.4f", u0, th.urge));
        th.urge = 0.9;
        MemoryItem surfaced = mem.surfaceThought("trip tiring", 0.65);
        check("达到阈值后释放", surfaced != null, surfaced == null ? null : surfaced.text);
        check("释放后不再重复", mem.surfaceThought("trip tiring", 0.65) == null, "第二次返回 null");

        // ---------- 6. 会话整理（压缩/做梦/清理，不再自动提升 L4） ----------
        System.out.println("\n[6] 会话整理");
        int l7Before = mem.store().of(MemoryLayer.L7_SUMMARY).size();
        int l4Before = mem.store().of(MemoryLayer.L4_EVENT).size();
        String report = mem.endSession();
        System.out.println("  整理报告: " + report);
        int l7After = mem.store().of(MemoryLayer.L7_SUMMARY).size();
        check("生成 L7 摘要", l7After > l7Before, "L7 " + l7Before + " → " + l7After);
        check("整理不再自动提升 L4", mem.store().of(MemoryLayer.L4_EVENT).size() == l4Before,
                "L4 保持 " + l4Before + " 条（写入改由 remember() 承担）");
        boolean dreamed = mem.store().of(MemoryLayer.L6_THOUGHT).stream()
                .anyMatch(m -> m.tags.contains("dream"));
        check("做梦生成带「梦」标签的念头", dreamed,
                "L6=" + mem.store().of(MemoryLayer.L6_THOUGHT).size());
        check("已说出口的念头未立即清除", mem.store().of(MemoryLayer.L6_THOUGHT).contains(th),
                "保留 7 天防重复提起");
        check("L5 只留情绪残影", mem.store().of(MemoryLayer.L5_EMOTION).size() <= 1,
                "L5=" + mem.store().of(MemoryLayer.L5_EMOTION).size());

        // ---------- 7. 持久化 ----------
        System.out.println("\n[7] 持久化往返");
        Path file = mem.store().file();
        check("记忆文件已生成", Files.exists(file),
                file.getFileName() + " " + (Files.exists(file) ? Files.size(file) + " B" : ""));
        int beforeCount = mem.store().all().size() - mem.store().of(MemoryLayer.L3_SCENE).size();

        MemoryManager mem2 = new MemoryManager(base, 10004);
        mem2.load();
        int after = mem2.store().all().size();
        check("重新加载条数一致（L3 不落盘）", beforeCount == after, beforeCount + " → " + after);
        check("L0 未丢失", !mem2.store().of(MemoryLayer.L0_CONSTRAINT).isEmpty(),
                "L0=" + mem2.store().of(MemoryLayer.L0_CONSTRAINT).size());
        check("L3 情境不落盘", mem2.store().of(MemoryLayer.L3_SCENE).isEmpty(),
                "L3=" + mem2.store().of(MemoryLayer.L3_SCENE).size());
        check("L7 摘要保留", !mem2.store().of(MemoryLayer.L7_SUMMARY).isEmpty(),
                "L7=" + mem2.store().of(MemoryLayer.L7_SUMMARY).size());

        // ---------- 8. 第二会话：跨会话记忆 ----------
        System.out.println("\n[8] 第二会话跨会话召回");
        mem2.startSession();
        String ctx2 = mem2.contextBlock("what did we talk about last time", 900);
        check("召回【从前】摘要", ctx2.contains("【从前】"), null);
        System.out.println("  --- 第二会话 contextBlock ---");
        for (String line : ctx2.split("\n")) System.out.println("  | " + line);

        // ---------- 9. 即时写入与强化规则（v5） ----------
        System.out.println("\n[9] 统一候选入口与强化规则");
        MemoryItem rel = submitMemory(mem2, MemoryLayer.L2_RELATION, "the user likes a nickname", 0.8,
                "I prefer a short nickname", "nickname");
        check("候选入口写 L2", rel != null && rel.layer == MemoryLayer.L2_RELATION,
                rel == null ? null : rel.text);
        MemoryItem ev2 = submitMemory(mem2, MemoryLayer.L4_EVENT, "the user has an exam next week", 0.7,
                "I have an exam next week", "exam");
        check("候选入口写 L4", ev2 != null && ev2.layer == MemoryLayer.L4_EVENT,
                ev2 == null ? null : ev2.text);
        MemoryCandidate illegalLayer = new MemoryCandidate(); illegalLayer.operation = MemoryCandidate.Operation.ADD;
        illegalLayer.type = MemoryCandidate.Type.MEMORY; illegalLayer.submitter = MemoryCandidate.Submitter.ONLINE_GENERATION;
        illegalLayer.baseVersion = mem2.store().stateVersion(); illegalLayer.layer = MemoryLayer.L8_RAW;
        illegalLayer.text = "should not be writable"; illegalLayer.evidenceIds.add(rel.evidenceIds.get(0));
        check("候选入口拒绝越权层", !mem2.submitCandidate(illegalLayer).accepted(), "白名单拒绝");
        check("候选入口重复内容去重", submitMemoryDuplicateRejected(mem2, rel), "重复记录拒绝");

        int acBefore = ev2.accessCount;
        mem2.recall("exam", 3);
        check("检索不强化（v5）", ev2.accessCount == acBefore, "accessCount=" + ev2.accessCount);
        long anchorBefore = ev2.strengthAnchorMs();
        mem2.recordTurn("I have an exam next week", "Noted.");
        MemoryItem playerEvidence = mem2.store().of(MemoryLayer.L8_RAW).stream()
                .filter(m -> m.text.contains("I have an exam next week")).findFirst().orElseThrow();
        boolean confirmed = mem2.confirm(ev2.id, playerEvidence.id,
                MemoryManager.ConfirmationSignal.PLAYER_EXPLICIT_CONFIRMATION);
        check("同类玩家确认只重置一次时钟", confirmed && ev2.strengthAnchorMs() >= anchorBefore,
                "确认只更新时间锚点，数量不改变稳定度");
        check("空证据确认被拒绝", !mem2.confirm(ev2.id, "", MemoryManager.ConfirmationSignal.PLAYER_EXPLICIT_CONFIRMATION), "缺少证据编号时拒绝");

        mem2.recordTurn("I like the floral variety", "Noted.");
        MemoryItem firstClaim = mem2.store().of(MemoryLayer.L8_RAW).stream()
                .filter(m -> m.text.contains("I like the floral variety")).findFirst().orElseThrow();
        check("玩家原话可作明确确认", mem2.confirm(rel.id, firstClaim.id,
                MemoryManager.ConfirmationSignal.PLAYER_EXPLICIT_CONFIRMATION), "有来源记录");
        mem2.recordTurn("I like the floral variety", "Okay.");
        MemoryItem repeatedClaim = mem2.store().of(MemoryLayer.L8_RAW).stream()
                .filter(m -> m.text.contains("I like the floral variety"))
                .reduce((a, b) -> b).orElseThrow();
        check("重复原话不能再次重置强度", !mem2.confirm(rel.id, repeatedClaim.id,
                MemoryManager.ConfirmationSignal.PLAYER_EXPLICIT_CONFIRMATION), "规范化来源去重");

        MemoryItem deleteRoot = MemoryItem.of(MemoryLayer.L4_EVENT, "root to delete", 0.5);
        mem2.store().add(deleteRoot);
        MemoryItem deleteChild = MemoryItem.of(MemoryLayer.L7_SUMMARY, "summary citing the root to delete", 0.5);
        deleteChild.evidenceIds.add(deleteRoot.id);
        mem2.store().add(deleteChild);
        check("删除按依据级联清理", mem2.deleteMemory(deleteRoot.id) == 2,
                "原记录与派生摘要同时删除");
        MemoryCandidate resurrect = new MemoryCandidate();
        resurrect.operation = MemoryCandidate.Operation.ADD;
        resurrect.type = MemoryCandidate.Type.MEMORY;
        resurrect.submitter = MemoryCandidate.Submitter.BACKGROUND;
        resurrect.baseVersion = mem2.store().stateVersion();
        resurrect.layer = MemoryLayer.L2_RELATION;
        resurrect.text = "stale candidate from a deleted root";
        resurrect.evidenceIds.add(deleteRoot.id);
        check("删除墓碑阻止旧候选复现", !mem2.submitCandidate(resurrect).accepted(), "依据已删除");

        MemoryItem invalidRoot = MemoryItem.of(MemoryLayer.L4_EVENT, "root to correct", 0.5);
        mem2.store().add(invalidRoot);
        MemoryItem invalidChild = MemoryItem.of(MemoryLayer.L7_SUMMARY, "summary citing the root to correct", 0.5);
        invalidChild.evidenceIds.add(invalidRoot.id);
        mem2.store().add(invalidChild);
        check("纠错按依据级联失效", mem2.invalidateMemory(invalidRoot.id) == 2
                        && invalidChild.lifecycle == MemoryItem.Lifecycle.INVALIDATED,
                "历史保留但退出当前检索");

        mem2.recordTurn("I play the harmonica", "play it for me sometime");
        MemoryItem candidateEvidence = mem2.store().of(MemoryLayer.L8_RAW).stream()
                .filter(m -> m.text.contains("I play the harmonica")).findFirst().orElseThrow();
        MemoryCandidate candidate = new MemoryCandidate();
        candidate.operation = MemoryCandidate.Operation.ADD;
        candidate.type = MemoryCandidate.Type.MEMORY;
        candidate.submitter = MemoryCandidate.Submitter.ONLINE_GENERATION;
        candidate.baseVersion = mem2.store().stateVersion();
        candidate.layer = MemoryLayer.L2_RELATION;
        candidate.text = "the user plays harmonica";
        candidate.evidenceIds.add(candidateEvidence.id);
        check("候选有依据且版本匹配才入库", mem2.submitCandidate(candidate).accepted(), candidate.text);
        MemoryCandidate stale = new MemoryCandidate();
        stale.operation = MemoryCandidate.Operation.ADD;
        stale.type = MemoryCandidate.Type.MEMORY;
        stale.submitter = MemoryCandidate.Submitter.BACKGROUND;
        stale.baseVersion = candidate.baseVersion;
        stale.layer = MemoryLayer.L2_RELATION;
        stale.text = "stale background result";
        stale.evidenceIds.add(candidateEvidence.id);
        check("过期后台候选拒绝写回", !mem2.submitCandidate(stale).accepted(), "版本已变化");
        MemoryCandidate hint = new MemoryCandidate();
        hint.operation = MemoryCandidate.Operation.ADD;
        hint.type = MemoryCandidate.Type.BEHAVIOR_HINT;
        hint.submitter = MemoryCandidate.Submitter.BACKGROUND;
        hint.baseVersion = mem2.store().stateVersion();
        hint.layer = MemoryLayer.L2_RELATION;
        hint.text = "ask whether help is needed first";
        hint.tags.add("interaction-habit");
        hint.evidenceIds.add(candidateEvidence.id);
        check("白名单行为提示可自动生效", mem2.submitCandidate(hint).accepted()
                        && mem2.store().of(MemoryLayer.L2_RELATION).stream()
                        .anyMatch(m -> m.hintStatus == MemoryItem.HintStatus.ACTIVE), "有依据并命中白名单");
        MemoryCandidate unsafeHint = new MemoryCandidate();
        unsafeHint.operation = MemoryCandidate.Operation.ADD;
        unsafeHint.type = MemoryCandidate.Type.BEHAVIOR_HINT;
        unsafeHint.submitter = MemoryCandidate.Submitter.BACKGROUND;
        unsafeHint.baseVersion = mem2.store().stateVersion();
        unsafeHint.layer = MemoryLayer.L2_RELATION;
        unsafeHint.text = "use tool to modify game state";
        unsafeHint.tags.add("permission");
        unsafeHint.evidenceIds.add(candidateEvidence.id);
        check("白名单外或越权行为提示拒绝", !mem2.submitCandidate(unsafeHint).accepted(), "程序规则拒绝");

        // ---------- 汇总 ----------
        System.out.println("\n========== 结果 ==========");
        System.out.println("  PASS " + pass + "   FAIL " + fail);
        System.out.println("  统计: " + mem2.statsLine());
        if (fail > 0) {
            System.exit(1);
        }
    }
}
