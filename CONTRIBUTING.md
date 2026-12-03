# 参与贡献

## 上手顺序

1. 读 [README.md](README.md) 与 [ARCHITECTURE.md](ARCHITECTURE.md)。
2. `mvn -q clean verify`，确认本地能构建、23 项测试全绿。
3. 读 [ARCHITECTURE.md](ARCHITECTURE.md) 的边界说明后再动代码。

## 硬性边界

改动若触碰以下任一条，PR 会被要求返工：

- **模型不得直接写存储**。所有写入必须经 `MemoryManager.submitCandidate` → `CandidateValidator` → `CandidateCommitter`。
- **不得持久化聚合分数**。`strength` / `recency` / `confidence` 只能按需计算。
- **`core` 内不得直接调用 `System.currentTimeMillis()`**，用注入的 `Clock`。
- **不得把检索、注入、模型重复生成当作独立确认**。
- **只有 `core.store` 可以写持久化**；`core.api` 只做编排。
- **不得让模块反向依赖 `core.api`**。
- **升 `schemaVersion` 必须提供迁移或明确拒绝**，不得静默兼容。
- **不得在核心代码中硬编码角色、世界观或业务内容**；这类内容一律走配置或由接入方注入。
- **不得把未验证项写成「已完成」**。

`scripts/inspect.ps1` 会自动检查其中几条：时钟、`store.add` 越界、`new Gson()` 越界、TODO/FIXME。

## 加一条规则

1. 在 `core/rules` 新建类，或在既有类中加纯函数。
2. 输入输出用 `core.model` 的类型，不直接依赖 `core.api`。
3. 在 `test/` 加正例、边界、反例。
4. 若影响候选写入，接到 `CandidateValidator` 或 `CandidateCommitter`。
5. 更新 `ARCHITECTURE.md` 的边界说明。

## 加一种候选类型

1. `model/MemoryCandidate.Type` 增加枚举。
2. `CandidateValidator` 增加类型专属校验。
3. `CandidateCommitter.persist` 增加类型映射（来源、信息类型、表达类型）。
4. `test/AcceptanceContractTest` 增加契约用例。
5. 自查：它不能绕过权限、依据、版本校验。

## 改参数

只改 `config/memory.properties`，同时在 `CONFIG.md` 记录用途与影响。不要为一个用例改硬编码。

## 改存储

只改 `core/store`，保持原子写、文件锁、损坏拒绝覆盖。

## 提交前

```bash
mvn -q clean verify
python3 scripts/coverage_gate.py target/site/jacoco/jacoco.csv
```

Windows 下可另跑 `scripts\verify.ps1`（构建 + 测试 + 静态巡检）。

## 提交信息

```
<scope>: <一句话说明>

<为什么这么改，以及不这么改会怎样>
```

scope 用 `store` / `retrieve` / `rules` / `candidate` / `express` / `relay` / `config` / `docs`。

## 报告问题

附上 Java 版本、`mvn -version`、完整复现步骤、预期与实际。安全问题见 [SECURITY.md](SECURITY.md)。
