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

## 仅开发者使用

```powershell
py -3 -B src/build.py qa
py -3 -B cp.py
py -3 -B src/Installer/tests.py dist/Littoral-World-3.0-Setup.exe lab/install-test development/install-test.json
```

最后一条要求 lab/install-test 尚不存在。它在项目内创建仿真根目录和独立测试实例，向这个仿真根目录写入测试标记及模拟缺损文件，验证版本隔离、拒绝覆盖、改档、备份卸载与恢复。不得将目标改为真实游戏路径。用作构建输入的本地依赖只读。

src/QA 是额外的测试模组，使用独立身份和专用目录，通过游戏 API 新建或重开私有世界。它会搭建、拆撑、引爆和验证灾害。只有 run.py 通过专用 JVM 参数注入，不在玩家版注册。不要在个人世界或已有日常实例上执行测试。development/plans 是内部验证序列，不是玩家聊天命令。部分测试需要先有特定回归现场，例如已保存的高空浮岛案例。原始世界和第三方游戏文件不随包分发。

development 下还包含独立算法测试、审查用例和性能统计脚本。部分脚本依赖私有测试生成的数据或之前的隔离输出目录，部分与模拟类型一起单独编译。不要把这些目录直接合并进生产 classpath。发布脚本 release.py 会核对特定发布构建的测试清单及验证数据，普通本地重建只需前述玩家版命令。

参考[预算与依赖](预算与依赖.md)与[已知限制](已知限制.md)。

## 离线回归

在仓库根目录运行玩家版构建和 `py -3 -B cp.py` 后，用 PowerShell 7 逐项执行。以下脚本按默认 Windows 安装路径查找 JDK 25。运行前请检查本机安装，测试时使用新的源码目录，勿覆盖自己的数据。

```powershell
./development/basin/verify.ps1
./development/basin/verify.ps1 strait
./development/rigid/verify.ps1
./development/structure/verify.ps1
./development/blast/verify.ps1
./development/damage/verify.ps1
./development/damage/verify-grid.ps1
./development/immersion/verify.ps1
./development/hydroview/verify.ps1
py -3 -B development/hydroqa/test_analyse.py
```

夹具包括模拟港口的方块变更与视角数值、海峡的列高和类别、刚体求解的数字回放，不包含存档、玩家数据或客户端。离线故障注入会记录模拟的 GPU 错误，请同时核对退出代码和末行 PASS。原始现场分析脚本可能需要自建场景的数据，不能将历史观测当作这次测试的结果。

用户安装包所需的是 dist 中的 EXE 和同一轮生成的三个 CMD，以及本仓库的授权与用户说明。历史 `release.py` 专用于带原始验收记录的内部归档，不能用来代替公开源码目录或作为普通构建的必需步骤。
