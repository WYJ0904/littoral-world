# Littoral World 3.0 源码

在 Windows x64 的短路径中解压到新目录。生产代码和测试工具分开编译。开发时仅在 lab 下使用全新的本地测试目录，不要把测试程序或数据复制进自己的日常实例。

## 重建玩家版

准备与“预算与依赖”相同的本地授权基础实例、Java 25 JDK、.NET Framework 4.8 和 Python。开发构建使用 Python 3.15。构建脚本默认从 %APPDATA%/.minecraft 读取本地运行库，基础实例名为 26.4.1-Fabric 0.20.1。可在 PowerShell 中分别使用 MC_HOME、MC_INSTANCE、MC_JDK 指定游戏根目录、完整基础版本文件夹以及 JDK 根目录。

```powershell
py -3 -m pip install -r src/Surface/requirements.txt
py -3 -B src/Surface/generate.py src/Surface/build
py -3 -B src/Surface/audit.py src/Surface/build
py -3 -B src/build.py world shader
py -3 -B src/Installer/make.py dist
```

Littoral 的体积数据已包含在 src/Littoral，若要重新生成可运行 py -3 Tools/build_cloud.py src/Littoral。Surface 使用分材质生成器和原创资源，版本保持 2.5。独立配置模板由 src/Installer/make.py 生成。

src/build/world-core.bin 只包含原创模组和资源。本地单独编译的完整模组 JAR 还含从合法游戏提取的四份世界生成模板，不要随包再分发。安装器通过 .NET 编译与嵌入资源，在玩家本机从校验通过的游戏模板重建 Terra 配置。EXE 二次构建后哈希可能变动，请使用同一轮生成的安装脚本。

## 模块入口

| 目录 | 责任 |
|---|---|
| src/World/src/dynamics/rigid | 姿态、惯量、宽相位、接触、摩擦、旋转与破断 |
| src/World/src/dynamics/structure | 承力传递、接缝失效与连通分组 |
| src/World/src/dynamics | 服务端事件、原方块所有权、存档、动态碰撞、爆炸、风水受力和客户端姿态 |
| src/World/src/tempest/hydro | 地表高度带、按需扩展的水域、通量、体积收支与共享快照 |
| src/World/src/tempest | 本地天气、指令、侵蚀、村民避险、浸没、船只和水面渲染 |
| src/World/src/littoral | 配置、世界创建、Iris、普通流体网格与控制入口 |
| src/World/src/terra、harbour | 随机地形、原版结构入口和聚落 |
| src/World/resources | 模组元数据、混入清单、着色器和语言资源 |
| src/Installer | 仅创建独立实例的安装器、校验和测试 |

爆炸与水灾的方块转交都通过同一个动态世界。网格体和构件按同一份状态推进。原生掉落权只授予一次，悬空或被预算拦下的目标不会提前写到落点。


本仓库不含内部验证记录、运行控制脚本和测试世界。测试模组只能用于隔离环境。
