# 提椠 Math 当前架构

本文说明提椠 Math 的 pipeline、模块与包边界，以及新平台接入时需要实现的接口。取舍及其演变见
[ADR 索引](adr/README.md)。套件级约束见主仓库 [tiqian/AGENTS.md](../../tiqian/AGENTS.md)。

## 分层

```text
engine（平台无关内核）
  core            源码范围、AST、数学样式、资源上限、布局结果模型
  parser          TeX 子集：tokenizer、宏展开、命令与环境
  font.opentype   OpenType MATH 表读取、预生成快照、字形重放 cmap
  font            平台接口：MathFontFace、测量结果类型、MathTextRunProvider、渲染预检
  layout          noad 布局、断行、呈现排布计划、能力判定、调试 dump

platforms（平台层，实现 font 接口并负责绘制）
  jvm/skia        Skia / Skiko 字体后端、Canvas 重放、把 Lete 打包为 classpath 资源（不依赖 Compose）
  android/font    Android Typeface / Paint 字体后端、Canvas 绘制、内置 Lete assets
  compose/compose Compose 呈现：按 target 选择上面两个后端之一，只负责宿主测量与滚动容器

conformance       内核行为测试：TeX oracle、结构 golden、语料扫描（以 jvm/skia 为参考后端）
font/*            字体工具：MATH 元数据预生成、Gradle 插件、可选 STIX 字体；font/lete 是 Lete 源字体目录
scanner, preview  语料扫描 CLI 与桌面预览工具
```

依赖只向下：`parser` 与 `font.opentype` 依赖 `core`；`font` 依赖 `core` 与 `font.opentype`；
`layout` 依赖以上全部。`engine` 不依赖任何平台模块，也不包含字体文件；平台源集只放标准库
缺失能力的 actual（目前只有 `sha256Hex`）。四个包在同一个 Gradle 模块内，方向不由编译器强制，
靠 review 维持（见 ADR 0002）。

## Pipeline

```text
TeX 源码
  -> MathParser（tokenizer → 宏展开 → 命令 / 环境）
  -> MathParseResult：AST + 诊断，节点携带 source range
  -> MathLayoutEngine.prepare / layout
       MathLayoutPass 按 noad 类型分派到 MathLayout*.kt
       字形、度量与构件证据经 MathFontFace 取自平台后端
       常量、变体与组装件取自 OpenTypeMathFont（MATH 表）
  -> MathLayoutResult：盒子、字形与规则位置、结构化 decision、诊断
  -> breakIntoLines / breakResponsiveDisplayLines：行内片段与展示公式断行
  -> MathFormulaCapabilityEngine：分类诊断 + 渲染预检，得到 Ready 或 FallbackRequired
  -> MathRenderPlan：生成整式、行内片段、断行或带标签展示公式的平台无关排布计划
  -> 平台渲染器（SkiaMathRenderer / AndroidMathRenderer）按 MathRenderPlan 重放绘制
```

`MathLayoutResult` 是唯一的几何真值。前端只重放其中的字形与规则，不重新排版、不补偏移。

解析器在 `MathDisplayNormalization.kt` 统一处理显式换行、盒内标签提升和环境位置诊断。
单字符 ASCII 词元和常用符号的固定表只保存与输入无关的值，每次解析独立记录源码范围。
盒子命令的参数读取和恢复集中在 `MathParserBoxArguments.kt`，颜色字面量由 `MathPaintColorParser.kt` 解释。
已注册宿主宏时，先检查词元流中首次命中的控制词和输出预算边界。两者都未触及时直接使用原词元流。
从首个命中或预算边界开始展开时，前缀仍占用输出预算，余量为零时也允许后续宏展开为空。
宿主宏按定义惰性编译模板，仅对含参数标记的模板逐项替换。无标记模板仍读取声明的全部参数。
每次展开独立维护输出、预算与有序调用路径。调用栈各层只读取本层的参数，遇到循环才为诊断保留路径快照。
输出数量与中间替换工作量分别计费。
宏展开与语法解析分别按次复用重复的错误消息，每张表最多 64 项。诊断条数、顺序和源码范围按出现位置记录。

同一公式要适配多个宽度时，`MathFormulaCapabilityEngine.prepare(source)` 返回绑定当前引擎的
解析结果。调用 `evaluate(options)` 时先检查解析诊断，再按本次参数布局并预检。Compose 按源码与引擎
在当前组合中复用准备结果，宽度和字号等约束变化会触发重新求值。单次调用仍可用 `evaluate(source, options)`。
宿主文字按实际测量样式复用。纯色和行高由呈现层处理，有效字号和字重随文字请求传入。
画刷、透明度和字距等仍参与测量样式判等。一次求值的文字回放目录和布局结果共同标识该次求值，
颜色适配也使用这个标识，避免对完整布局做结构比较。
公式无法完整呈现时整体返回 `FallbackRequired`，不接受部分成功。

## layout 包的文件组织

| 文件 | 内容 |
| --- | --- |
| `MathLayoutEngine.kt` | 公共入口：`MathLayoutOptions`、`MathLayoutEngine`、`MathFormulaProductionPipeline` |
| `MathLayoutPass.kt` | 单次布局的可变状态、测量作用域与 noad 分派 |
| `LayoutDecisionLog.kt` | 区分正式布局、仅测宽的试排和需要保留上下标解释的箭头标签测量 |
| `GlyphOutlineMeasurements.kt` | 单次布局内按字体、字形、字号位模式和样式复用轮廓测量 |
| `SymbolResolutionDecisions.kt` | 单次布局内复用符号选择的只读说明。每个符号仍独立解析字形并记录源码范围 |
| `MathLayoutHostText.kt` | 宿主文本请求、证据校验、文字盒与字形放置 |
| `MathLayoutVerticalConstructions.kt` | 竖向构件的部件测量、放置与顶部笔画证据 |
| `ExtenderBudget.kt` | 整式的伸缩构件计数和测量复用时的预算校验 |
| `AlignmentRowMeasurements.kt` | 嵌套单行对齐环境的超宽判断及伸缩构件预算校验 |
| `ArrowLabelMeasurements.kt` | 伸缩箭头标签的固定脚标样式测量及解释数据 |
| `MathLayoutChildren.kt` | 组合子盒的字形、绘制规则与宿主文字，保留各子盒的逻辑基线 |
| `MathLayoutGeometryExtents.kt` | 盒子几何范围与 TeX clean box 度量 |
| `MathLayoutConstants.kt` | TeX、LaTeX 与 amsmath 的排版常量 |
| `MathLayout{Lists,Scripts,Fractions,Radicals,Delimiters,Accents,Operators,Limits,Tables,EquationTags,Boxes,TextSymbols}.kt` | 各类 noad 与构件 |
| `SideScript{Horizontal,Vertical}Placement.kt`、`RadicalDegreeHorizontalPlacement.kt` | 上下标与根指数的纯几何放置规则 |
| `TeXMathSpacing.kt` | XeTeX noad 间距矩阵 |
| `MathResolvedDimensions.kt` | TeX 尺寸单位换算后的校验 |
| `MathLayoutSupport.kt` | 布局各文件共用的小工具与常量 |
| `MathLayoutInlineFragments.kt` | 从布局结果提取可断行的行内片段 |
| `MathLineBreaker.kt` | 公共断行入口、行内贪心选段与资源超限处理 |
| `MathLineGeometry.kt` | 行宽增量测量、按优先级伸缩间距、行内与展示公式共用的行几何 |
| `MathResponsiveDisplayBreak.kt` | 展示公式的资源检查、逐行放置、实际锚点校正与居中 |
| `MathResponsiveLineSelection.kt` | 合法断点、续行缩进与回退策略 |
| `MathResponsiveLineSearch.kt` | 固定缩进下的代价计算、最优断点搜索与行区间还原 |
| `MathResponsiveRangeWidths.kt` | 不可分段的最小宽度、自然锚点与候选行宽测量 |
| `MathTaggedDisplayReplayState.kt` | 带标签展示公式的重放状态：等待完成、固定在视口内的子句、末行基线 |
| `MathRenderPlan.kt` | 跨前端共用的盒子排布计划：整式、单片段、墨迹紧致留白、断行与带标签分层 |
| `MathFormulaCapability.kt` | 能力判定：分类诊断并调用平台的渲染预检 |
| `MathConstructionOwnership.kt` | 单个盒子内的构件绘制索引，供归属校验、颜色适配、渲染预检与重放使用 |
| `MathReplayPreflight.kt` | 按绘制顺序检查整式和行内片段的构件归属、宿主文本与字体冲突 |
| `MathAuthorColorAdaptation.kt` | 作者颜色在宿主主题下的适配 |
| `BackgroundFillIndex.kt` | 按绘制顺序查询最上层背景，跳过不覆盖目标点的连续区块 |
| `MathLayoutDebugDump.kt` | 布局结果的结构化 dump |

断行与布局双向调用（方程标签与展示行在布局阶段就需要断行结果），因此留在 `layout` 包内按文件
拆分，没有独立成包。

横向列表在 `MathLayoutLists.kt` 中展开作用域、测量节点并确定相邻原子的间距。列表仅包含一个
已完成排版的组且没有额外间距时，外层复用该组的字形和规则，只更新盒子的源码范围。各层的
分组决策仍按原顺序记录。调试文本按需生成，直接向同一缓冲区写入字形、规则和片段信息。

分式、上下标和上下限先决定子盒的位置，再将放置结果直接写入父盒。根号先完成不带指数的
盒子，普通根式可直接返回这份几何结果，根指数另按盒子的逻辑高度和深度定位。根号与顶线
共享绘制组，被开方项和根指数各自保留原有分组与颜色。

字体返回的 `MeasuredMathGlyph.inkBounds` 使用字形局部坐标。生成 `MathGlyphPlacement` 时，
墨迹已平移到所属盒子的坐标系。作者颜色适配在该坐标系中采样底色，构件组按已放置的墨迹取并集。
盒子进入父盒时，字形位置和墨迹一起平移。原点平移只有在构件归属和各坐标数值（包括零的符号）
都保持不变时才复用原字形。

相邻片段间最多有一个合法断点。片段数表明可能超出预算时，预检才按实际断行规则计数，
在创建断点列表前报告超限。行内与展示公式共用这项检查。没有内部断点时直接排版，
有断点时在测量各不可分段的同一趟扫描中，按整行的自然间距确定续行锚点。

响应式断行先判断整行是否放得下。整行代价为零且没有更早的同分断点时可以直接放置。
如果关系符处的首行也能达到零代价，先根据余下片段自然宽度的上界判断续行是否必然有正代价。
只要仍可能同分，就按原规则从较早的终点开始比较。
当每个不可分段都超出视口且笔尖只向前移动时，每行都要付出溢出代价。用整式推进量、
每次断行最多能舍弃的间距和单精度运算的舍入上界估算分行代价下界。只有该下界随行数递增，
且两行的下界已严格高于整行实际代价，才直接选择整行。
对以最后一个超宽段结尾的连续区间，若笔尖只向前移动且每段推进量都超宽，
在区间内部断行必定产生至少两行溢出。按上述方法只计这个区间的推进量，得到分行代价下界。
用从开头排到区间末端的实际代价与之比较。若区间后还有短项，先按本档缩进求出后续最优代价，
把断点罚分和后续代价一并计入比较。仅在下界严格更大时跳过区间内部的断点，区间两端仍可断行。
负步进、大间距或舍入使判断不确定时按原规则搜索。
其余情况按起点从后向前逐个考察候选终点，保留不可分段的最小宽度与各起点的最优选择。
各档缩进共用一次搜索的临时数组，每档保留独立的断点路径。每个起点只记录所选行的溢出原因，
沿最优路径检查续行是否需要回退缩进。选定缩进后，将首尾片段索引直接交给行排版。
行内和展示断行都使用 `LineFitter`，同一次断行内复用测量状态和间距调整缓冲区。
行内断行选定一个区间就生成该行，展示断行等块内对齐完成后再生成各行。

负字距可能让逻辑宽度缩小，但已有墨迹的跨度只会增加。如果每一步都向前，逻辑宽度也提供
安全下界。此时即使行末没有墨迹，也能判定后续行宽必定超限。如果后面还有可吸收前缀的
超宽段，搜索会把这些段必需的最小推进量计入溢出代价下界。到达视口右边界后，还能使用从该边界
起笔逐项累加得到的保守终点。探测与排版采用相同的浮点加法顺序，均排除段末间距。只要还可能降低总代价，就继续考察
后续断点。额外空间随断点数线性增长，最坏情况下仍可能遍历所有候选区间。

`MathRenderPlan` 的区间度量和绘制共用坐标与尺寸计算。只请求 `MathRenderMetrics` 时，
一次扫描就能返回宽、高和首行基线，无需为每个片段创建定位对象。Compose 的行内测量策略
仅复用最近一次有效断行宽度对应的计划或失败诊断。策略替换后重新计算，子组件仍按当前约束测量。

显式多行展示公式开启自动换行后，`MathLayoutDisplays.kt` 先根据运算符、标点和标签识别可能合并的
行组。仅在相关作者行超出视口时才拼接正文。宏展开导致源码范围重叠时，按严格包含关系选出
需要试排的行，保留原有试排顺序。每个展示行独立完成断行，随后按行号把结果交给
`MathLayoutTables.kt` 的 `placeTable` 放置。即使同一个宏产生内容和源码范围都相同的行，
每一行仍保留各自的构件和宿主文字标识。

嵌套的单行 `aligned` 和 `split` 在外层测宽时可能多次遇到同一张表。一次布局内，表节点、样式、
字母表、字号缩放和标签状态相同的试排可复用超宽判断，每次命中仍要扣除原有伸缩构件预算。
涉及宿主文字请求、箭头标签或待固定子句时保留原测量路径。正式布局独立生成绘制对象和解释。

表格解析在单元格完成时移交节点列表，行结束后只清理含标签的单元格。计算列宽时按行遍历实际
单元格，缺失的尾列按零宽处理。即使表格声明了大量空列，也无需为每列扫描所有行。

## 平台接口

新平台需要实现的接口都在 `org.tiqian.math.font`：

1. **`MathFontFace`**：对已选定的 OpenType MATH 字体做 shaping、单字形测量、轮廓边界与构件
   基字形查询。返回的 `MeasuredMathRun` 必须能被同一后端按 glyph id 重放。
2. **`MathReplayableFontFace`**：声明该后端能预检并重放布局接受的全部字形放置。Compose 前端
   只接受这一类 face。
3. **`MathTextRunProvider`**（可选）：`\text{...}` 与 CJK 文字原子交给宿主文字系统排版，返回
   逐字形的 `MeasuredMathRun` 或不透明的 `MathHostTextBox`。见
   [公式中的宿主文字](host-text-run-provider.md)。
4. **`MathFormulaRenderPreflight`**：在宣布 Ready 之前检查布局结果能否在本平台完整绘制，例如
   轮廓是否可取、重放 face 归属是否唯一。

Android 和 Skia 都用 `MathLayoutResult.inspectReplayBoxes` 先完成每个盒子的公共检查，再由各自的
后端验证字形和构件轮廓。一次 `inspect` 内字体目录须保持稳定。普通字形仅共享成功的检查结果，
按字体和字形编号区分，轮廓模式还要区分字号。构件仍逐组校验，失败仍保留各盒子的源位置。

多字重字体族可继承 `MathReplayableFontFamily`。绑定字重时按距离稳定排序，同等距离保留声明顺序。
内核统一处理回退原因和字形归属，平台管理字体的加载与释放，并可在 `acceptsOperator` 中检查额外的构件证据。

单字体适配器共用 `MathFontFace.resolveSymbol` 和 `resolveOperator` 的默认实现。普通运算符使用
请求的样式，构件基字形使用正文样式。字体族仍可独立选择回退字体。Skia、Android 和组合覆盖
字形统一通过 `openTypeScriptLevel` 映射 OpenType 的 `ssty` 级别。

`MathFontFace.resolveSymbols` 的默认实现统一完成批量符号校验、后端码点选择和源码区间映射。
平台通过 `shape` 返回字形及 UTF-16 偏移，补充平面字符的两个码元都映射到同一个请求区间。

宿主文本与 Skia 文字适配器通过 `utf16ClusterEnds` 计算每个字形对应的下一个不同 UTF-16 偏移。
正序或逆序时线性扫描，混排时按逻辑偏移排序。多个字形可以共享同一段源码。

平台层负责字体加载、shaping、字形度量、轮廓与绘制。TeX 样式、noad 间距、上下标位置、构件
选择与断行属于内核；平台缺少某项证据时返回具名的 unavailable 原因，由内核转成诊断，平台不得
自行补偿。

OpenType 组装的连接校验和伸缩件数量选择位于 `MathGlyphAssemblySelection.kt`。XeTeX 模式按
原始部件记录测量高度，重复出现的伸缩件仍逐个计算接合量和坐标。不同记录即使字形编号相同，
也保留各自的连接约束。

竖向构件在同一次组装内按字形编号复用测量，放置坐标和伸缩件预算仍逐件计算。
Android 和 Skia 各为每个字体实例缓存至多 512 项轮廓探测结果，键包含字形编号、字号和横向偏移的精确值。
顶部笔画证据和轮廓回放能力各自保留。缓存不持有原生路径，随字体关闭而释放。

Skia 端按字体和字形缓存以 em 表示的紧致轮廓边界，按请求字号缩放，供 TeX clean box 与构件测量使用。
普通绘制还要覆盖抗锯齿像素。非空轮廓沿用 [Skia CoreText 的覆盖规则](https://skia.googlesource.com/skia/+/refs/heads/main/src/ports/SkScalerContext_mac_ct.cpp#362)，
向外取整后各扩一像素，并保留原生后端报告的更大范围。无轮廓时沿用后端报告的边界，空格不增加墨迹。
两种测量共用相同的字形前进量。

## 内置字体

默认数学字体 Lete Sans Math 不在 `engine` 中。已审查的源字体与 MATH 快照放在数据目录
`font/lete/resources/`（不是 Gradle 模块），由根构建以 `leteJvmResources` 交给 JVM 端使用：

- `platforms/jvm/skia` 把它打包为 classpath 资源 `/org/tiqian/math/fonts/`，由
  `org.tiqian.math.font.skia.LeteSansMath` 加载；
- `engine` 的 jvmTest 把它当作字体 fixture 读取，不依赖任何平台模块；
- 发布构建带 `-PtiqianCompiledMathResources=true` 时，根构建的 `prepareLeteRuntimeResources`
  换成编译后的运行时字体，上面两处同时改用这份字体，因此测试与发布物一致；
- `platforms/android/font` 在 Android assets 中保留同名副本，由 `AndroidMathFontFamily` 加载。

两份文件的身份（文件名与源 SHA-256）统一记录在 engine 的 `LeteSansMathPrebakedData`，
`font/metadata-generator` 用它校验两处副本。预生成快照在附着字体字节前用 `sha256Hex` 校验
身份：JVM 与 Android 用 `MessageDigest`，其他 target 用 common 中的实现，校验逻辑本身只有一份。

## 测试归属

| 位置 | 测什么 |
| --- | --- |
| `engine` commonTest / jvmTest | 解析、宏、资源上限、断行代价、OpenType 读取；不依赖平台后端 |
| `conformance` | 需要字体文件与后端的内核行为：TeX oracle、结构 golden、语料扫描 |
| `platforms/jvm/skia` jvmTest | Skia 适配器本身：轮廓、缓存、字体族 fallback、渲染预检 |
| `platforms/jvm/skia/src/sharedTest` | 上面两者共用的测试 fixture，两个测试源集各自编译同一目录 |
| `platforms/compose/compose` jvmTest | Compose 测量与绘制 |
| `platforms/android/font` androidTest | Android 后端（真机） |

结构 golden 位于 `conformance/src/test/resources/goldens/`。行为变化需要更新时：

```shell
TIQIAN_UPDATE_GOLDEN=1 ./gradlew :conformance:test --tests 'org.tiqian.math.conformance.GeometryGoldenTest' --rerun-tasks
```

然后逐项检查 golden diff，再不带该变量重跑。

## 接入新平台

1. 新建 `platforms/<host>/<backend>` 模块，依赖 `:engine`。
2. 实现 `org.tiqian.math.font` 中的 `MathReplayableFontFace` 与 `MathFormulaRenderPreflight`；需要宿主文字时实现
   `MathTextRunProvider` 及对应重放目录。
3. 实现平台画布渲染器，按 `MathRenderPlan` 与 `MathLayoutResult` 重放字形、规则与构件路径，不读取 AST、不重新计算位置。
4. 从 `font/lete/resources` 打包内置 Lete 字体（JVM 系平台可直接用 `leteJvmResources`），
   身份以 `LeteSansMathPrebakedData` 为准；若需要另存副本，把它加入 `font/metadata-generator` 的
   校验列表。
5. 在 `conformance` 中实现 `ConformanceMathBackend` 测试接口并运行全部一致性用例（当前参考实现为
   `SkiaConformanceMathBackend`）。
