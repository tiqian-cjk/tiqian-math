# ADR 0003: 平台无关内核与显式平台接口

Status: Accepted (2026-10-17)

## Context

ADR 0002 把四个内核模块合并为 `engine`，并把宿主后端移到 `platforms/`。合并后仍有几处让
“内核与平台的边界”难以从代码结构读出：

- 平台需要实现的 `MathFontFace` 埋在 `layout/MathGlyphSource.kt` 里，与测量数据类型、TeX 语义
  请求混在一起；`MathTextRunProvider` 同样散在 `layout` 中。
- 内核里有一个叫 `MathComposeFontFace` 的接口，含义是“后端能预检并重放全部放置”，与 Compose 无关。
- `engine` 带有 `jvmMain` 与 `androidMain`：前者打包 Lete 字体与 classpath 加载器，后者是一份与
  前者逐字相同、只因为调用 `java.security.MessageDigest` 才分出来的快照校验类；JS target 没有这个类。
- 内核行为测试（TeX oracle、结构 golden、语料扫描）住在 `platforms/jvm/skia` 的 jvmTest 中，
  与 Skia 适配器自身的测试混在一起。
- 平台无关的盒子排布计划（`RenderPlan`）、LaTeX 物理磅值密度换算与预生成清单加载函数留在
  `platforms/compose/compose`，Skia 画布重放逻辑也写在 Compose 模块中，且 `platforms/jvm/skia`
  依赖了 Compose Gradle 插件。
- `MathLayoutEngine.kt`、`MathLineBreaker.kt` 与 Compose 的 `TiqianMath.kt` 超过 1000 行。

## Decision

1. **平台接口独立成包 `org.tiqian.math.font`**（仍在 `engine` 模块内）。`MathFontFace`、测量结果
   类型、语义字形请求、`MathTextRunProvider` 与渲染预检 `MathFormulaRenderPreflight` 从
   `org.tiqian.math.layout` 移入，平台需要实现的接口因此都在这一个包里。平台实现已经位于
   `org.tiqian.math.font.{skia,android}`，OpenType 模型位于 `org.tiqian.math.font.opentype`，接口放在
   它们的父包。`MathComposeFontFace` 更名为 `MathReplayableFontFace`，旧名不保留。
   调用预检的能力判定引擎 `MathFormulaCapabilityEngine` 留在 `layout`。

2. **断行留在 `layout` 包内，按职责拆文件。** 布局阶段的方程标签与展示行需要调用响应式断行，
   断行又依赖布局的片段提取与内部度量，独立成包只会产生包之间的双向依赖。`MathLineBreaker.kt`
   拆为行内片段提取、行内断行与行几何、展示公式响应式断行三个文件；`MathLayoutEngine.kt` 拆为
   公共入口、`MathLayoutPass` 与几何范围扩展函数；`TiqianMath.kt` 拆为公共入口、能力边界与
   排布容器。全部为纯移动或“成员函数原样搬出为同包 internal 扩展函数”。

3. **`engine` 不放字体与平台加载器，平台源集只放标准库缺失能力的 actual。**
   - 快照校验的摘要改为 `internal expect fun sha256Hex`：JVM 与 Android 共用 `jvmAndAndroidMain`
     中的一个 `MessageDigest` actual，其他 target 用 common 中的 FIPS 180-4 实现。`VerifiedOpenTypeMathSnapshot` 合并为一份放进
     commonMain，所有 target 可用。commonTest 在每个 target 上交叉校验两种实现输出一致。
   - Lete 源字体与快照移到数据目录 `font/lete/resources/`。根构建据
     `-PtiqianCompiledMathResources` 决定源字体还是编译后的运行时字体，以 `leteJvmResources` 交给
     `platforms/jvm/skia`（classpath 资源）与 engine jvmTest（字体 fixture）。两者因此总是看到同一份
     将要发布的字体，engine 的构建也不再引用平台模块路径。
   - JVM 加载器 `org.tiqian.math.font.opentype.LeteSansMath` 移到 jvm-skia 并更名为
     `org.tiqian.math.font.skia.LeteSansMath`，classpath 资源路径不变。Android 继续在
     `platforms/android/font` 打包同一份 assets。字体身份 `LeteSansMathPrebakedData` 仍在 engine。

4. **与 UI 框架无关的呈现几何归入 `engine`，Skia 绘制归入 `platforms/jvm/skia`。**
   - 整式、行内片段、墨迹紧致留白、负字距逻辑宽度还原、断行及带标签展示分层计划以 `MathRenderPlan`
     放入 `org.tiqian.math.layout`，LaTeX 绝对磅值按像素密度换算以
     `MathLayoutOptions.withDensityScaledLatexDimensions` 放入 `org.tiqian.math.layout`，预生成字体包
     清单读取 `loadPackagedMathFontFamilySpec` 放入 `org.tiqian.math.font.opentype`。
   - Skia 画布重放移入 `platforms/jvm/skia` 的 `SkiaMathRenderer`（同时支持文本块批量绘制与矢量轮廓导出，
     与 `AndroidMathRenderer` 对称）；`platforms/jvm/skia` 移除 Compose 插件，直接依赖 `org.jetbrains.skiko`。
   - `platforms/compose/compose` 只保留 `@Composable` 入口、宿主文字测量、滚动容器与状态记忆。

5. **新增不发布的 `:conformance` 模块**，承载需要字体文件与后端的内核行为测试，当前以
   `platforms/jvm/skia` 为参考后端。判定标准：测试调用 Skia API（`org.jetbrains.skia.*`）或 Skia 适配器
   的内部状态（轮廓缓存、测量缓存、字体族 fallback、渲染预检）时留在 jvm-skia，其余迁入。所有用例通过
   `ConformanceMathBackend` 接口获取字体 face、宿主文字探针与能力判定引擎，由单一
   `SkiaConformanceMathBackend` 绑定参考后端。两边都要用的测试 fixture 放在
   `platforms/jvm/skia/src/sharedTest/`，两个测试源集各自编译这一份源码。

## Consequences

- Maven 坐标与发布模块数不变。`math-engine` 的 JVM jar 不再包含 Lete 字体；`math-compose` 通过
  `math-jvm-skia` 获得同一份字体，Compose 用户不受影响。只依赖 `math-engine` 并直接调用
  `LeteSansMath` 的 JVM 代码需要改为依赖 `math-jvm-skia` 并更新 import。
- tiqian-markdown 的 import 随包移动同步更新（pre-release，无兼容转发）。
- 发布工作流在编译版字体上仍运行 `:engine:allTests`（`MathAssemblyAndKernTest`、
  `OpenTypeGlyphReplayFontTest` 读取 `leteJvmResources`），另加
  `:platforms:jvm:skia:jvmTest --tests 'org.tiqian.math.font.skia.LeteSansMathTest'` 覆盖移走的加载器测试。
- 结构 golden 移到 `conformance/src/test/resources/goldens/`，更新命令改为 `:conformance:test`。
- 行为不变的证据：`./gradlew build` 通过，Android instrumented / device test 源码均能编译，
  golden 零 diff，迁移前后测试断言全部通过。
- 新平台后端接入一致性测试时，只需在 `conformance` 中为该后端实现 `ConformanceMathBackend`。

## Alternatives

- **接口包命名为 `engine` 或 `backend`。** `engine` 已是整个内核模块的名字，再用作包名会让
  “engine 模块里的 engine 包”无法与 `layout` 区分；`backend` 是新造的词，而平台实现已经在
  `font.*` 之下。
- **断行独立为 `org.tiqian.math.linebreak`。** 见 Decision 2，会形成双向包依赖。
- **所有 target 只用 common SHA-256。** 桌面 JVM 实测（Lete Regular 470 KB、STIX 820 KB）
  稳态比 `MessageDigest` 慢 6 到 8 倍，每份字体冷启动多 4 到 8 ms；Android 未测。摘要只在加载
  字体时算一次，但它在启动路径上，平台摘要的 actual 只有几行，因此保留。
- **新建 `font/lete` 发布模块。** 与 `font/stix` 对称，但会新增 publication，与 ADR 0002 压缩
  Central 文件配额的目标相反；内置字体本来就由各平台模块按宿主格式打包。
