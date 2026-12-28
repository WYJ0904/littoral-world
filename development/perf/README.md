# 独立游戏性能采样

本目录只包含开发期 QA 工具。游戏内计时点在 `src/QA/src/survey/Telemetry.java` 和 `src/QA/src/survey/mixin/TickTime.java`。它们随私有 survey 模块编译，不进入玩家用的模组。

## 接入

- 在客户端 mixin 清单注册 `TickTime`。它围绕 `IntegratedServer.tickServer(BooleanSupplier)` 的 HEAD 和 RETURN 记录每次调用的开始、结束、目标预算、暂停状态及服务器 tick 序号。
- 在 `Minecraft.renderFrame(Z)V` 调用 `Lcom/mojang/renderpearl/api/device/GpuSurface;present()V` 之后立即执行 `Telemetry.present()`。在 `Minecraft.runTick` 返回时、`Lab.tick` 之前执行 `Telemetry.frame()`，用于独立核对循环次数。只按提交数计算帧率。
- 由客户端的 QA 指令分发调用 `Telemetry.command(m, a, dir)`。它只接受启用 `lw.disposable` 的隔离测试环境。开始采样要求集成服务器存在、玩家已进入世界、当前未暂停。

## 采样

1. 创建本轮专用输出目录。由测试执行方启动私有隔离客户端后，将**本轮客户端的数字 PID** 传给监控，运行 `py -3 development/perf/monitor.py PID RUN_DIR`。监控只申请进程查询及等待权限，目标自然退出后自动收尾。不要复用已经含有 `hardware.json` 或 `sensors.csv` 的目录。
2. 统一渲染目标为 1920×1080、均衡配置、关闭垂直同步与帧数限制。固定资源包、视距、模拟距离及后端。等待初始加载、光影编译和区块生成稳定。采样期间关闭拍照、录制、编码、额外逐帧跟踪和重型诊断。
3. 建议使用 `survival`、`collapse`、`tnt`、`compound` 四个不同场景名。准备场景后用 `perf start NAME` 开窗，再用真实玩法或测试场景触发负载。可用 `perf mark LABEL` 记录脚本时间点，最后 `perf stop`。每次重复使用唯一名称或独立目录。保留窗口间冷却时间，给文件写入和场景重置留出空间。
4. 记录事件是否真实发生。时间标记只能证明脚本走到了该命令。需另核对坍塌方块、TNT 引信与爆炸、复合天气及实际湿区日志。不得把静止预热或截图过程算作负载实测。
5. 客户端、监控均退出后运行 `py -3 -B development/perf/report.py RUN_DIR [OTHER_RUN_DIR ...] [--out REPORT_DIR]`。离线汇总仅依赖 Python 3.10+ 标准库，跨平台可用。不同轮次分开列出。默认输出至第一个输入目录。

## 证据与边界

每个窗口有一份 `perf-NAME.csv` 原始事件和一份同名 JSON。CSV 中的纳秒值相对开窗时刻。跨越开始边界的 tick 允许负起点，结束时尚未返回的调用记为 `open_tick`。JSON 在 CSV 成功关闭后写入，记录起止时钟锚点、实际游戏设置、GPU、资源包、Iris 状态、场景标记以及事件数。

游戏帧和循环各预留 65,536 条，服务器调用预留 8,192 条。采样期间只向内存追加，停止后写出。计数溢出、事件缺失或时间顺序错误会阻止生成正常结果。缺少有效提交时，不用客户端循环频率替代。日志扫描只能识别已记录的 QA 截图、跟踪指令，不能排除外部录屏。

Windows 监控默认约每 500 ms 读取一次。进程工作集来自 Windows，专用显存与最忙 3D 引擎来自该 PID 的 PDH 计数器，整卡占用和显存来自 NVML，默认选择索引 0，可指定 `--adapter N`。设备名需与实际渲染器核对。整机和整卡数据包含其他程序的影响。无数据时保留空值。采样峰值可能遗漏短峰。

输出包括 `perf-report.md`、`perf-summary.csv` 和 `perf-summary.json`。Markdown 附统计方法，CSV 含每个计数器的有效样本数和边界间隔，JSON 还保留场景标记与起止配置。窗口按 Java 单调时钟计时。系统数据按相同 PID 和 Unix 时间戳中点对齐，使用左闭右开区间。起止时钟差漂移超过 50 ms 或锚点读取跨度超过 20 ms 时停用资源对齐并出具警告。

## 自检

运行 `py -3 -B development/perf/test_report.py -v` 验证统计公式、跨界 tick、PID 隔离、时钟偏差和截断拒绝。测试仅使用临时目录内的构造数据，不启动游戏，不提供任何游戏性能结论。
