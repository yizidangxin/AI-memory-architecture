# 接入说明

接入方需提供 `IdentityProvider`、`VisibilityPolicy`、`RelayPolicy` 与 `Clock` 四个实现。身份必须来自服务器认证会话；模型不能选择 uid/npcId，也不能直接写文件。

## 八个接入点

| # | 时机 | 动作 | 失败处理 |
|---|---|---|---|
| 1 | 登录 | 认证后 `load()` 并 `startSession(identity)` | 未认证拒绝读取；加载损坏不得覆盖数据。 |
| 2 | 发言 | `recordTurn`，保留原始证据 | 不把模型推断伪装成原始陈述。 |
| 3 | 服务器事件 | `recordServerEvent` 或提交可信事件候选 | 仅映射服务器核实过的事件。 |
| 4 | 转述 | `RelayPolicy` 校验后 `recordSocialTransmission` | 拒绝无根证据、越权或超跳数转述。 |
| 5 | 生成前 | `contextBlock(query, budgetChars)` + `recentTurns(n)` | 检索不可用则跳过记忆，使用普通兜底。 |
| 6 | 模型返回 | 转为 `MemoryCandidate` 并 `submitCandidate` | 依据、版本、类型或权限失败则拒绝并审计。 |
| 7 | 删除请求 | 身份绑定后 `requestDelete` / `deleteMemory` | 只删当前分区，扫描派生项并阻止旧任务重建。 |
| 8 | 下线 | `endSession` 并安排后台整理 | 不推进外部时间；旧快照不能覆盖新状态。 |

## 四个契约接口

```java
@FunctionalInterface
public interface IdentityProvider { Identity current(); }

@FunctionalInterface
public interface Clock { long nowMs(); }

public interface VisibilityPolicy {
    boolean canSee(Identity viewer, MemoryItem record);
    Set<String> visibleFields(Identity viewer, Identity target);
}

@FunctionalInterface
public interface RelayPolicy {
    boolean canRelay(Identity speaker, Identity recipient, MemoryItem record);
}
```

`IdentityProvider.current()` 返回 null 时 `MemoryManager` 抛 `SecurityException`，这是有意的 fail-closed 行为。

## 组装 prompt 时不要只注入记忆

记忆块回答「记得什么」，不回答「刚才聊到哪」。若 prompt 每轮只有记忆块，而记忆块本身变化不大，模型输入就近乎恒定，输出必然重复——提高 temperature 也救不回来，因为它只增加随机性、不增加信息量。

生成前应同时取最近对话：

```java
String memory = mem.contextBlock(userInput, 900);
List<ConversationTurn> turns = mem.recentTurns(6);   // 与配置里的轮数保持一致

StringBuilder prompt = new StringBuilder();
prompt.append("【记忆】\n").append(memory).append('\n');
prompt.append("【最近对话】\n");
for (ConversationTurn turn : turns) {
    if (!turn.userText().isBlank())      prompt.append("用户：").append(turn.userText()).append('\n');
    if (!turn.assistantText().isBlank()) prompt.append("角色：").append(turn.assistantText()).append('\n');
}
prompt.append("【用户现在说】\n").append(userInput);
```

`recentTurns` 按时间正序返回，已剥离库内存储的说话人前缀，未配对的单边发言保留为半填空轮，不做相关性过滤、不构成确认信号。

另一个常见诱因：**人格 prompt 里的台词示例会被模型当标准答案照抄**。要么明确标注「仅示范风格，不要照抄」，要么只给风格描述不给整句示例。

## 示例与降级

`integration/FakeServerAdapter.java` 演示八个触点；脚本会编译并运行它。示例身份与授权策略均为假值，不能用于生产。适配器建议控制在 300 行内。

uid/npcId 由服务器身份绑定；换号必须切换分区。断连结束会话，重连摘要拼接由服务器决定。检索或后台不可用时跳过记忆、不猜身份、不改外部状态；模型不可用时由接入方返回预设文本。
