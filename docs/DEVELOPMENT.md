# 构建与协议验证

[操作指南](../README.md) · [版本记录](CHANGELOG.md) · [OkHttp 维护说明](OKHTTP_RTT_ADAPTER.md)

| 核对项 | 版本与范围 |
|---|---|
| Android 发布版 | [v0.17.0 · 975e8be](https://github.com/YYYKblue/surface_robot_app/tree/v0.17.0)，Kotlin / Jetpack Compose |
| 机器人适配基准 | [feature/RTK · 4d4a778](https://github.com/YYYKblue/surface_robot/commit/4d4a778566b1cb9d36299fbba9edc9722bcb17a5)，水面 `f1-operator-v1`、水下 `under-operator-v1` |
| 后续兼容性核对 | [feature/cover · 04ff629](https://github.com/YYYKblue/surface_robot/blob/04ff629806c71a2f4a24ae52f91c40dc923c66f8/src/f1_area_patrol/README.md)，水面网关解码器与基准一致，巡游驱动和路径跟踪在 Nano 端调整 |

## 构建与检查

环境：JDK 17、Android SDK Platform 36、Build Tools 35.0.0、Gradle 8.13、AGP 8.13.2、Kotlin 2.3.20；min API 26，target API 36。设置 `ANDROID_HOME`，或在未入库的 `local.properties` 中设置 `sdk.dir`。

```powershell
.\gradlew.bat assembleDebug testDebugUnitTest lintDebug
```

首次构建需访问 Gradle、Google Maven 与 Maven Central。报告位置：

- 单元测试：`app/build/reports/tests/testDebugUnitTest/index.html`
- Lint：`app/build/reports/lint-results-debug.html`

调试 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。本地 `dist/` 存放 APK、源码 ZIP 和 SHA-256 清单，不随 Git 克隆。已发布的安装包可从 [GitHub Release](https://github.com/YYYKblue/surface_robot_app/releases/tag/v0.17.0) 获取。

### 自动检查

推送到 `main`、向 `main` 提交拉取请求，或手动触发 [Android 工作流](../.github/workflows/android.yml) 时，GitHub Actions 使用 JDK 17 构建调试 APK、执行单元测试和 Lint。失败时可在运行页面下载已有的测试和 Lint 报告，保留 7 天。工作流不发布 APK，也不运行需要外部参考仓库的 ROS 测试。

## 核对协议

在项目根目录运行 PowerShell。首次使用需要 Git、Python 3 和上游仓库读取权限。已有参考仓库时只核对提交，避免覆盖本地修改。

```powershell
$ref = 'reference/surface_robot_RTK_20261215'
$pin = '4d4a778566b1cb9d36299fbba9edc9722bcb17a5'
if (!(Test-Path -LiteralPath $ref)) {
    git clone --no-checkout https://github.com/YYYKblue/surface_robot.git $ref
    if ($LASTEXITCODE -ne 0) { throw '克隆失败' }
    git -C $ref checkout --detach $pin
}
if ((git -C $ref rev-parse HEAD) -ne $pin) { throw '请核对参考仓库版本' }
python tools/check_gateway_contract.py --reference $ref --forward-boost --continuous-drive --task-map-management --cleaning-speed
```

上面的检查使用仓库自带的出站样例。要验证实际测试报文，先运行上面的 Android 单元测试，确认 `app/build/reports/contracts/` 已生成下列 JSON，再在同一 PowerShell 会话执行。

```powershell
$reports = 'app/build/reports/contracts'
foreach ($name in 'patrol','water-map','on-demand','map-management','resume') {
    python tools/check_gateway_contract.py --reference $ref --captured "$reports/$name-wire.json"
    if ($LASTEXITCODE -ne 0) { throw "验证失败 $name" }
}
python tools/check_underwater_contract.py --reference $ref --captured "$reports/underwater-v4-wire.json"
```

`WaterRuntimeReplayTest` 使用 `app/src/test/resources/water-runtime-*.jsonl.gz` 中的两组入站消息。它们取自[上游受管会话测试](https://github.com/YYYKblue/surface_robot/blob/4d4a778566b1cb9d36299fbba9edc9722bcb17a5/src/f1_operator_gateway/test/test_water_runtime_ros.py)，使用合成传感器并关闭硬件输出，临时目录前缀已统一。运行 Android 单元测试即可离线回放，覆盖室内无卫星输入、湖心无回波、快照预览与重载、定位、巡游启停和断点继续。

### 在 Linux 上重新采集 ROS 回放

这是可选的上游集成测试。使用已配置 ROS 2 Humble、colcon、Cartographer、Cyclone DDS 和上游依赖的 Ubuntu 22.04 或 WSL。在项目根目录执行下列命令。第一次构建使用上面准备好的参考仓库，从 Git 提取固定提交的 `src/`，无需旧的 tar 包。

```bash
bash tools/ros/rtk-linux-build.sh
# 将下面的路径换成上一步输出的 ROS workspace
ws=$HOME/.cache/pad-rtk-4d4a778.XXXXXXXX
# 若系统已配好依赖，可跳过此行。以下命令复用 ROS 环境的 NumPy 和 certifi。
python3 -m pip install --no-deps --target "$ws/test-deps" websockets==10.4 pyproj==3.6.1 transforms3d==0.4.2
bash tools/ros/rtk-linux-test.sh "$ws"
```

构建脚本也可接收参考仓库路径作为首个参数。仅使用自己刚构建的工作空间。测试限定本机 ROS 通信，使用合成传感器数据。日志、JUnit XML 和原始 JSONL 写入 `app/build/reports/contracts/`，同名报告会被覆盖。采集插件不会改写仓库中的压缩回放文件。保留需要的报告后可以清理临时工作空间。Gradle clean 会删除本机的构建报告。

### 旧版回归的前提

日常构建和 Android 离线回放无需旧版参考目录。两个协议检查脚本默认读取 `reference/surface_robot_RTK_20261215`。水下 V4 检查默认读取 Android 单元测试生成的 `underwater-v4-wire.json`。三个 `generate_*_fixture.py` 生成器会覆盖已纳入版本控制的测试数据，因此必须用 `--reference` 指定目标快照。复测旧版地图、水下 V6 或重新生成历史回放数据时，需要先恢复对应快照。旧命令见[发布时的构建说明](https://github.com/YYYKblue/surface_robot_app/blob/v0.17.0/README.md#构建与检查)。机器人 B 的 H7 Nano 服务位于独立 ROS 工作空间，平板的本机报文测试无法验证该服务的实际部署。

## 机器人端与兼容性

全功能需要受管入口，独立网关不提供建图与地图管理：

```bash
ros2 launch f1_operator_gateway operator_system.launch.py \
  workspace_root:=/home/nvidia/surface_ws bind_address:=0.0.0.0
```

按上游默认关闭硬件输出进行联调。机器人 A 的室外建图还需要配套的接口、雷达驱动、水域建图、定位、巡游和网关服务。旧 PAVO2 驱动不发布保留原始无回波信息的 `/pavo2_scan/water`。平板安装不会部署或重启 Nano，现场请按 [Nano 部署说明](https://github.com/YYYKblue/surface_robot/blob/4d4a778566b1cb9d36299fbba9edc9722bcb17a5/DEPLOY_NANO.md)核对软件版本。

新版接收 `indexed8_zlib` 地图和独立 `tracks`、`diagnostics`，同时兼容旧 JSON 栅格、内嵌轨迹及诊断。清洗速度仅在网关声明 `cleaning_speed_v1` 且控制器回报有效时可设置；旧 `forward_boost` 布尔协议保留兼容代码与契约验证，当前清洗页使用数值入口。

暂停续跑、删除和卸载分别通过 `task_resume`、`map_delete`、`map_unload` 能力协商。需要部署配套 Nano 网关及清洗控制器；360° 雷达和定位参数的更新属于机器人端，不由 APK 修改。

连续输出通过 `continuous_drive_percent_v1` 协商，并动态核对遥测 `drive_output` 的 `min=0/max=100/step=1/firmware_protocol_version=3/available=true`。声明新能力却缺少有效数据或固件未就绪时禁止手动输出；未声明能力的旧网关保留三档。完整功能需要相应 Nano 网关/串口桥与 F103 v3 固件，更新 APK 不会更新机器人或下位机。

v3 的 25/50/75% 对应相对中位 PWM 偏移 100/200/300 μs，100% 对应 400 μs；物理遥控器仍用旧三档的 125/250/375 μs 标度，不能把相同数字视为相同输出。界面分别显示 App 请求和新鲜 F103 回报，RC 回报标为独立档位。手动页调速不修改自动任务参数。

“定位已稳定”不等于所选任务可启动：以该任务的 `can_start` 和原始阻断原因为准。稳定版修复了 Nano 受管启动时空控制器配置的继承问题，需部署相应 ROS 版本；更新 APK 无法替代该修复。

## 水面控制时序

遥测年龄包括网络回调收包后的等待和网关 `server_queue_ms`，不以解码完成时刻刷新，不直接相减 Nano 与平板墙钟。手动输入由专用后台发送器按约 50 ms 节拍发送，界面只更新当前意图快照与刷新时间；无输出时不持续发 STOP 占用控制端。序号由发送器生成，断线不重放旧运动或离散命令。

界面意图快照达到 250 ms 未刷新时，后台撤销并锁住旧意图；界面恢复后新按键即可继续，刷新旧快照不会复活旧动作。失焦、触摸取消、切页、退后台、日志导出和离散操作均撤销后台意图；重连需完成握手并重新操作。这个 250 ms 期限用于约束后台使用旧意图，不改变 App 800 ms 遥测门槛、网关默认 250 ms 手动输入看门狗或串口桥默认 250 ms 指令有效期。

新协议还检查下位机控制反馈：CTRL/ACK 累计年龄均需小于 400 ms，串口已连接、Nano 控制源、READY/ACTIVE、已解锁且结果 OK。串口连接标识、控制源或 epoch 改变会停止并清除旧动作。新版网关要求控制恢复后先收到中性输入；App 在下一次明确操作时自动先发中性帧，再按发送节拍发送新意图，观察状态本身不占用控制端。

发送 `manual_input`、`manual_stop` 或任务暂停/停止/取消时，若发现仍有待发送积压则立即断开，防止旧帧继续滞留；同步断连回调前先清除本地手动意图，避免旧状态覆盖断开状态。取消连接无法撤回已发到系统或网络中的字节，重连后仍需核对机器人任务状态。

## 地图限制与现场验收

室外 `indexed8_zlib` 水域图上限为 16,777,216 格，单轴 16,384 格。其余地图上限为 400 万格，单轴 8,192 格。单条文本接收限制为 32 MiB。压缩地图校验尺寸、索引和解压完整性，按最多 2,048 × 2,048 像素分块显示。实际大地图内存和时延仍需真机测量。当前为可信局域网 `ws://` 调试版本，TLS 使用系统证书信任。

本版尚未进行平板真机和实船验收。现场仍需验证 Wi-Fi 时延、地图坐标与船头、触摸/失焦/锁屏、Windows 与 Android 控制权交接、重连停止、输出归零时间和惯性漂移。测试渲染图属于本机软件验证，不是设备截图。

## 工程目录

```text
app/src/main/java/cn/surface/operator/
  core/                   协议、地图、状态门控与归约
  connection/             WebSocket、手动发送器、有界收包和后台地图解码
  mock/                   无硬件模拟网关
  ui/                     页面、地图与触摸交互
  OperatorViewModel.kt    会话、生命周期、请求与诊断
  MainActivity.kt         Android 入口
app/src/test/             单元、WebSocket、模拟流程与 UI 回归
tools/                   上游契约校验和回放生成
docs/                    构建、维护与历史版本记录
```
