# Littoral World 3.0

把地形、物理、天气、材质与光影组合到 Minecraft 单人世界中。

A single-player Minecraft project combining terrain, structural physics, local weather, textures and shaders.

[发行包](https://github.com/WYJ0904/littoral-world/releases/tag/v3.0-oss.1) · [源码](https://github.com/WYJ0904/littoral-world) · [官网](https://www.thewyj.uk)

## 安装

此版本处于公开测试阶段。解压 `Littoral-World-3.0-Installer.zip`，先读[安装与设置](01%20安装与设置.txt)和[预算与依赖](预算与依赖.md)，用 `Manage.cmd` 核对游戏根目录并创建独立实例。另见[天气指令](天气指令.txt)、[变更记录](变更记录.md)及[已知限制](已知限制.md)。

## 构建与验证

Windows x64，Minecraft Java 26.4.1，Fabric Loader 0.20.1 和 JDK 25。详见 [构建步骤](BUILD.md)。仅在隔离实例和可丢弃的新存档中测试，切勿在日常存档运行测试模组。 按顺序生成并审计 Surface、执行 `py src/build.py world shader`，再用 `py src/Installer/make.py dist` 生成安装器。通过测试实例检查新世界与天气。

[离线回归测试](BUILD.md#离线回归)覆盖结构、刚体、水体与安装器。

## 许可与维护

Original software by WYJ0904 — [https://www.thewyj.uk](https://www.thewyj.uk)

原创软件采用 [AGPL-3.0-only](LICENSE)，保留 [NOTICE](NOTICE) 中的署名与来源声明。历史 MIT 授权仍然有效。详见[署名示例](ATTRIBUTION.md)、[素材许可](ASSETS.md)及[第三方致谢](THIRD_PARTY_NOTICES.md)。

[贡献指南](CONTRIBUTING.md) · [私下报告安全问题](SECURITY.md)
