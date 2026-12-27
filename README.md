# Littoral World 3.0

把地形、物理、天气、材质与光影组合到 Minecraft 单人世界中。

A single-player Minecraft project combining terrain, structural physics, local weather, textures and shaders.

[下载](https://download.thewyj.uk/littoral-world) · [官网](https://thewyj.uk/) · [GitHub](https://github.com/WYJ0904/littoral-world) · [MIT](LICENSE) · [第三方致谢](THIRD_PARTY_NOTICES.md)

## 使用与验证

Windows x64，Minecraft Java 26.4.1，Fabric Loader 0.20.1 和 JDK 25。详见 [构建步骤](BUILD.md)。仅在隔离实例和可丢弃的新存档中测试，切勿在日常存档运行测试模组。 按顺序生成并审计 Surface、执行 `py src/build.py world shader`，再用 `py src/Installer/make.py dist` 生成安装器。通过测试实例检查新世界与天气。公开测试版，物理模型有范围限制。

## 维护

当前公开源码按需维护。请先阅读 [贡献说明](CONTRIBUTING.md)，安全问题请[私下报告](SECURITY.md)。
