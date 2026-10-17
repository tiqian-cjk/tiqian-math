# Lete Sans Math 源字体

这里是提椠 Math 默认数学字体 Lete Sans Math 的已审查源文件与 MATH 快照（`.tqmath`）。它不是
Gradle 模块，只是数据目录：

- 根构建把它作为 `leteJvmResources` 交给 `platforms/jvm/skia` 打包成 classpath 资源，并作为
  engine 测试的字体 fixture；带 `-PtiqianCompiledMathResources=true` 时两者都改用编译后的运行时字体。
- Android 在 `platforms/android/font/src/main/assets/` 保留同名副本，`font/metadata-generator`
  按 `LeteSansMathPrebakedData` 中的 SHA-256 校验两处一致。

许可证与来源见 [THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md)。
