# AGENTS.md

tiqian-math 是提椠（Tiqian）套件的数学排版层。套件级的事实来源与完整约束见主仓库
[tiqian/AGENTS.md](../tiqian/AGENTS.md)。布局结果必须可解释、可回放；golden/oracle 测试是
行为基准，重构不得引起 diff。

## 事实来源

- [docs/architecture.md](docs/architecture.md)：pipeline、包分层、平台接口、测试归属与新平台接入步骤。
- [docs/adr/README.md](docs/adr/README.md)：ADR 索引。改变既有取舍前先读相关 ADR。

## 模块边界

- **内核**：`engine`（artifactId `math-engine`）的实现都在 commonMain，按
  `org.tiqian.math.{core,parser,font.opentype,font,layout}` 分包；平台源集只放标准库缺失能力的
  actual（目前只有 `sha256Hex`）。`font` 是平台需要实现的接口
  （`MathFontFace`、`MathTextRunProvider`、`MathFormulaRenderPreflight`）。内核不放字体文件，也不调用平台 API。
- **平台层**：`platforms/jvm/skia`（`math-jvm-skia`）、`platforms/android/font`（`math-android-font`）
  实现字体接口、绘制与渲染预检，并各自打包内置 Lete 字体；`platforms/compose/compose`
  （`math-compose`）只做 Compose 呈现。平台层不决定 TeX 样式、间距、构件选择或断行，缺证据时
  返回具名原因。
- **测试**：需要字体文件与后端的内核行为测试放在 `conformance`（不发布）；平台模块只测适配器自身。
- **字体与工具**：`font/lete` 是 Lete 源字体数据目录（由根构建分发）；
  `font/{tooling,gradle-plugin,metadata-generator,stix}`、`scanner`、`preview`、`readme-sample`。

## Build 与验证

```shell
./gradlew build
```

结构 golden 位于 `conformance/src/test/resources/goldens/`。行为变化需要更新时，用
`TIQIAN_UPDATE_GOLDEN=1 ./gradlew :conformance:test --tests 'org.tiqian.math.conformance.GeometryGoldenTest' --rerun-tasks`
重新生成，逐项检查 diff 后不带该变量重跑。

所有 Android Gradle 任务需要 `ANDROID_HOME`。本地联调经
`../tiqian-markdown/scripts/enable-local-suite.sh` 发布 SNAPSHOT 到 mavenLocal；
单独发布用 `./gradlew publishMathComposeToMavenLocal -PtiqianVersion=<ver>-SNAPSHOT`。

正式版走 Central staging（`publishMathToCentral`）；alpha / 开发版走 Central Portal SNAPSHOT
通道（`publishMathToCentralSnapshots`，端点 `central.sonatype.com/repository/maven-snapshots/`，
凭证同 staging）。配额取舍见 [docs/adr/0002-engine-merge-and-platform-reorg.md](docs/adr/0002-engine-merge-and-platform-reorg.md)。

## 代码组织

与套件约定一致（约定而非 lint 强制，不要引入 ktlint 之类的工具）：

- 单个源文件尽量保持在 1000 行以下；新代码按功能簇分文件（layout 引擎按
  noad/构件类型如 `MathLayoutRadicals.kt`、`MathLayoutTables.kt`），超标文件按
  主仓库文档记录的机械等价手段拆分，并以 `./gradlew build` 全绿作为行为不变证据。
  内聚的数据词汇表（如 `MathAst.kt`）不为凑行数而拆。
- 主入口只做入口与接线（如 `preview` 的 `Main.kt`），实现放在按功能簇命名的文件里。

## 工作区与提交

工作区可能同时存在其他任务的改动。不要还原、格式化或提交无关文件；同一文件已有
并行改动时，先理解并在其上继续。提交沿用 `type(scope): subject` 单行标题，不加 body
与 trailer。
