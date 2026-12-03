# 依赖与构建产物

## 运行时依赖

| 依赖 | 版本 | 许可证 | 用途 |
|---|---|---|---|
| [Gson](https://github.com/google/gson) | 2.15.0 | Apache-2.0 | 记忆 JSON 序列化（`core.store` 唯一使用点） |

本库没有其它运行时依赖，不引入框架、数据库驱动、日志实现或网络库。

## 测试与构建期依赖

| 依赖 | 版本 | 许可证 | 用途 |
|---|---|---|---|
| [JUnit Jupiter](https://junit.org/junit5/) | 5.12.2 | EPL-2.0 | 单元 / 契约 / 回归测试，`test` scope |
| [JaCoCo](https://www.jacoco.org/jacoco/) | 0.8.12 | EPL-2.0 | 覆盖率采集与报告，构建期 |

## 构建产物

| 产物 | 路径 | 说明 |
|---|---|---|
| jar | `target/memory-library-3.0.0.jar` | 67 个 `core/*` class + `memory.properties`，不含 vendored 依赖 |
| 测试报告 | `target/surefire-reports/` | JUnit 结果 |
| 覆盖率 | `target/site/jacoco/` | JaCoCo HTML + CSV |
| 示例类 | `target/classes/integration/` | 仅在 `-Pexamples` 时编译，不进 jar |

`target/` 与 `build/` 均不入库，见 [.gitignore](.gitignore)。

## 离线构建

仓库不附带 Maven 发行版或预填的本地仓库。首次构建需要联网解析依赖：

```bash
mvn -q clean verify
```

需要完全离线时，先联网执行一次填充 `~/.m2/repository`，之后即可 `mvn -o clean verify`。
