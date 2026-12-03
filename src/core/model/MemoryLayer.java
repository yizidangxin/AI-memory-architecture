package core.model;

import core.model.*;
import core.store.*;
import core.rules.*;
import core.retrieve.*;
import core.candidate.*;
import core.express.*;
import core.audit.*;
import core.api.*;
/**
 * 九层记忆架构（L0 → L8）。
 *
 * <p>分层依据是「衰减速度」与「可变性」：越靠前的层越稳定、越不可变；
 * 越靠后的层越易失、越依赖时间。参数值集中在 {@link MemoryTuning}，含来源标注。
 *
 * <table>
 *   <tr><th>层</th><th>名称</th><th>内容</th><th>初始稳定度</th><th>是否衰减</th></tr>
 *   <tr><td>L0</td><td>约束</td><td>身份、语气、安全边界</td><td>∞</td><td>否</td></tr>
 *   <tr><td>L1</td><td>世界</td><td>世界观与常识设定</td><td>∞</td><td>否</td></tr>
 *   <tr><td>L2</td><td>关系</td><td>对某位玩家的好感、称呼、印象</td><td>60 天</td><td>是（慢）</td></tr>
 *   <tr><td>L3</td><td>情境</td><td>当前场景、坐标、队伍、时间</td><td>会话</td><td>登出即弃</td></tr>
 *   <tr><td>L4</td><td>事件</td><td>重要经历、承诺、赠礼</td><td>14 天 × 重要度</td><td>是（中）</td></tr>
 *   <tr><td>L5</td><td>情绪</td><td>此刻心情（残影）</td><td>2 小时</td><td>是（快）</td></tr>
 *   <tr><td>L6</td><td>念头</td><td>没说出口的话、想主动提起的话题</td><td>3 天</td><td>是（慢化）</td></tr>
 *   <tr><td>L7</td><td>摘要</td><td>每次登录会话的压缩摘要</td><td>30 天</td><td>是（慢）</td></tr>
 *   <tr><td>L8</td><td>原文</td><td>最近若干轮逐字对话</td><td>24 小时</td><td>是（滑窗+快）</td></tr>
 * </table>
 */
public enum MemoryLayer {
    L0_CONSTRAINT("L0 约束", Double.POSITIVE_INFINITY, 1.00, false),
    L1_WORLD("L1 世界", Double.POSITIVE_INFINITY, 0.95, false),
    L2_RELATION("L2 关系", MemoryTuning.L2_BASE, 0.90, true),
    L3_SCENE("L3 情境", 3600.0, 0.70, true),
    L4_EVENT("L4 事件", MemoryTuning.L4_BASE, 0.80, true),
    L5_EMOTION("L5 情绪", MemoryTuning.L5_BASE, 0.50, true),
    L6_THOUGHT("L6 念头", MemoryTuning.L6_BASE, 0.70, true),
    L7_SUMMARY("L7 摘要", MemoryTuning.L7_BASE, 0.75, true),
    L8_RAW("L8 原文", MemoryTuning.L8_BASE, 0.50, true);

    public final String title;
    /** 初始稳定度（秒）。越大越难忘。 */
    public final double baseStability;
    /** 注入 prompt 时的层权重。 */
    public final double promptWeight;
    /** 是否参与遗忘衰减。 */
    public final boolean decays;

    MemoryLayer(String title, double baseStability, double promptWeight, boolean decays) {
        this.title = title;
        this.baseStability = baseStability;
        this.promptWeight = promptWeight;
        this.decays = decays;
    }

    /** 会话级数据：登出即清，不落盘。 */
    public boolean ephemeral() {
        return this == L3_SCENE;
    }
}
