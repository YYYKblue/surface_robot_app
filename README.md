# 水面／水下机器人 Android 操作端

原生 Kotlin / Jetpack Compose 平板 App，分别通过 `f1-operator-v1` 水面网关和 `under-operator-v1` 水下服务连接 Nano。主要适配 11.5 英寸横屏，自动任务与手动驾驶页提供独立水下控制区。

当前版本 **v0.17.0**（版本码 19），对应 [`surface_robot/feature/RTK` 的 `4d4a778`](https://github.com/YYYKblue/surface_robot/commit/4d4a778566b1cb9d36299fbba9edc9722bcb17a5)。此安装包适用于 Android 平板，Nano 服务和固件由上游部署。

## 安装与使用

交付文件：

- 安装包 `dist/SurfaceOperator-0.17.0-debug.apk`
- 源码 `dist/SurfaceOperator-0.17.0-source.zip`
- 校验 `dist/SurfaceOperator-0.17.0-SHA256.txt`

`dist/` 为本地交付目录，不纳入源码版本管理。APK 使用开发调试签名；同包名、同签名且版本码更高时可覆盖升级，Android 通常不允许直接降级。Gradle 原始产物为 `app/build/outputs/apk/debug/app-debug.apk`。

1. 将 APK 安装到 Android 8.0 或以上设备，按系统提示允许该来源安装。
2. 启动“水面水下机器人”，进入“连接设置”，选择机器人 A（`192.168.1.188`）或机器人 B（`192.168.1.189`）。切换会释放当前手动操作并断开两条连接，各配置记住自己的地址。
3. 选定机器人后，可以点击“进入模拟模式”离线练习。模拟模式不连接网关或摄像头。
4. 实机使用时让平板和 Nano 接入同一局域网。水面网关默认端口 `8765`，水下网关默认端口 `8766`，两条连接可分别输入独立地址。
5. 手动页直接按住方向键操作，松开后停止相应方向。A 的水面任务使用现有清洗与水域巡游流程，B 使用 FAST-LIO 定位和 H7 弓字形覆盖流程。

## 机器人 B（189）

1. 在“建图”开始建图，切换到手动驾驶探索，返回后点“保存并结束建图”。Nano 在 `map/` 目录按时间戳保存地图。
2. 在“地图库”加载地图，等待 FAST-LIO 定位。回到“自动任务”点击“预览规划路径”。蓝色虚线表示规划，绿色实线显示当前运行的水面轨迹。
3. 选择“开始弓字形覆盖”运行水面任务。双机巡游前将水面船与水下机放在同一水平位置并保持同向。等网关确认水下就绪后点击“开始双机巡游（水下跟随）”。页面显示航段、水下累计前进时间和等待状态；“取消任务”发送给 Nano 结束巡游。
4. “摄像头”页可同时连接 USB 和 G11。USB 地址从 B 的 Nano 主机生成，默认 `rtsp://192.168.1.189:8554/usb`。
5. “诊断”页可查看设备状态。网关允许重启时，可在弹窗确认后重启 Nano 基础设备。

B 的实际建图、覆盖和双机跟随依赖 Nano 上的 H7 服务。部署和操作细节见[上游 B 控制台说明](https://github.com/YYYKblue/surface_robot/blob/8b2c44e22da2dedde0dc87a922ddbaf831999faa/operator_app/operator_app_189/README.md)。

## 机器人 A 的水域巡游、融合建图与水质

### 新建地图

机器人 A 的受管网关声明 `water_map_v1` 后，“建图”页提供环境选择。新建默认选室内，载入已有地图时自动沿用保存的环境和参数。旧版网关沿用原建图请求，旧地图也不会自动补画湖心。离线练习可选择机器人 A，进入模拟模式，自建地图或加载“演示湖心巡游”。

| 新建环境 | 建图要点 | 巡游初始间距 |
|---|---|---|
| 室内封闭水域 | 雷达匹配池壁和拐角，无需卫星信号。确认已有实测空闲栅格后再保存 | 0.80 m |
| 室外开阔水域 | 先靠岸配准，再用 RTK 固定解和 IMU 辅助定位。栅格默认 0.20 m，无回波推定半径默认 3.00 m | 4.00 m |

1. 开始建图需要有效雷达扫描。室外可选 0.05、0.10、0.20、0.25、0.50 m 栅格。推定半径为 0.10～30.00 m，至少一个栅格。参数只影响本次新建地图。
2. 室外先核对固定解和千寻差分，在有稳定回波的岸边开始。静置 3～5 秒，观察陀螺校准，再沿岸缓行约 5～10 m。进入“手动驾驶”后，底部会提示建图状态。确认已配准、固定解及连续航向有效、水域图持续写入后再驶向湖心。只绕岸一圈不会自动补齐整个湖面。
3. 室外地图用蓝灰色表示实测空闲，青色表示推定空闲，另有未知和占用两类。**推定区域仍可能有障碍，巡游没有新增实时避障或船体净空检查。** 断流期间可能留下空隙，需重新经过并检查。全图视野包含栅格外的测绘航迹。
4. 返回“建图”页，选择“保存快照并继续”或“保存并结束建图”。室外至少需要一帧已写入的水域观测，地图与位姿也须有效。在湖心无有效测距时，网关报告 `gnss_imu` 位姿仍可尝试保存。出现容量告警时先保存已有区域，再分区或用更粗栅格重建。超限也可能导致导出失败。
5. 在“地图库”预览同名主地图，核对图层、边界和快照航迹后再加载。室外地图的主文件、`.water.yaml`、`.water.pgm`、`.water.meta.json` 和可选航迹文件须成组保留在 Nano。详见[上游水域建图与巡游说明](https://github.com/YYYKblue/surface_robot/blob/4d4a778566b1cb9d36299fbba9edc9722bcb17a5/docs/WATER_MAPPING_AND_PATROL.md)。

### 定位和巡游

1. 新版网关加载底图后，到“自动任务”点击“开始定位”。在已建水域内按住船体中心位置，向实际船头方向拖动，核对后发布初始位姿。单天线 RTK 不能直接确定静止船头方向。旧网关继续使用载图后启动定位和控制器的流程。
2. 室外湖心可能先显示“可巡游”。平板分别检查巡游定位 `patrol_ready` 和清洗定位 `ready`，沿墙清洗仍需要可靠雷达匹配。旧网关缺少巡游专用字段时沿用原定位状态。选择“水域弓字形巡游”，点击“启用所选功能”。地图不支持某项功能时，页面会显示网关提供的原因。
3. 巡游需 `area_patrol_v1`。旧图通常从 0.80 m 开始，实际间距以当前控制器回读为准。可填 0.10～10.00 m，至少一个地图栅格。修改后点击“更新航线”，等待回读确认。该值与手动建图时的探索间距独立。规划、运行和暂停期间不能修改。
4. 核对蓝色虚线的长边方向、换行、绕行和接入位置后再点“开始巡游”。新版 Nano 从最近的规划点向剩余航程较长的一端执行。若希望尽量走完整条航线，请在预览的一端附近启动。绿色实线显示本次实走轨迹。完整预览航带数、本次航带进度和覆盖率分别显示，航段完成时覆盖率可能低于 100%。人工暂停后可在满足条件时继续原任务。[上游巡游规划说明](https://github.com/YYYKblue/surface_robot/blob/4d4a778566b1cb9d36299fbba9edc9722bcb17a5/src/f1_area_patrol/README.md)

### 水质

“水质 / Water”以中英文同时显示 pH 仪表、电导率、余氯、浊度和有效读数总数。探头回报的水温、盐度和总溶解固体（TDS）显示在对应卡片。待确认量程或电极常数时，主读数留空并显示有效的辅助量。通信中断或采样过期时，卡片显示相应状态。

巡游规划、融合定位、千寻连接及水质采集均在 Nano 执行。实机需要配套分支的软件、已配置的传感器和可用的地图。离线模拟可操作巡游全过程并查看示例水质读数。

## USB 与 G11 摄像头

A、B 均可在“摄像头”页独立连接两路视频。USB 地址从所选 Nano 主机生成，A 默认 `rtsp://192.168.1.188:8554/usb`，B 默认 `rtsp://192.168.1.189:8554/usb`。G11 可填写 IP 或免登录 RTSP 地址，默认 `rtsp://192.168.1.84:8554/stream=0`。视频走 RTSP/TCP，解码取决于平板硬件和摄像头输出。离开摄像头页或退到后台时释放播放器。A 的 USB 画面需要 Nano 已启用 [robot-a-usb-camera.service](https://github.com/YYYKblue/surface_robot/blob/684e53bf4ad59f1b009b8e9d1ef2739a90f80783/src/f1_operator_gateway/README.md#robot-a-usb-摄像头-rtsp)。

## 沿墙清洗速度

自动任务页选择清洗任务后，可用整数 **0～100** 设置四主电机沿墙前进辅助。滑条拖动时预览、松手后提交，也可用 ±1 微调。App 发送原始数值，由机器人按 `(value + 1) // 2` 映射到 **0～50 辅助挡位**：0 关闭、1/2 对应 1、50 对应 25、75 对应 38、100 对应 50。该值不是实测航速，也不修改手动驾驶速度或水下输出。

- 矩形与开放多边任务分别设置；先加载支持任务的地图，按当前网关流程等待所选控制器回报。仅任务开始前可修改，运行、获取控制权及暂停期间锁定。
- 分别显示准备设置值、待确认请求和机器人已确认值／辅助挡位；编辑及请求待确认时不能开始任务。成功回复和新鲜、匹配的任务回读都到达后才完成确认。失败、超时及断线不自动重发，恢复连接不提交旧草稿。
- 默认 0；暂停／继续、取消／完成保留当前控制器会话的设置，换图或控制器重启恢复 0。0 仅关闭前进辅助，滚刷和纠偏沿用原规则。
- 纠偏优先；船中心沿墙方向距墙端 ≤80 cm 后本墙段不再辅助，矩形补洗同时检查实际结束位置。纠偏、靠近和换边由机器人保持原有输出逻辑。
- 需要 `cleaning_speed_v1` 能力及配套 Nano 接口包、网关和清洗控制器；旧服务显示禁用提示，不回退到固定辅助挡位。APK 不部署机器人端软件，本轮未验证现场部署状态。

同步依据、协议与验证见 [v0.13.0 清洗速度同步](docs/OP3_CLEANING_SPEED_2026-11-16.md)。

## 双连接网络 RTT

水面顶部、水下控制区分别显示平板 ↔ Nano 的网络往返延迟，每 500 ms 在各自实际控制 WebSocket 上发送标准 Ping，并使用匹配 Pong 和本机单调时钟计时。无需两端对时，也无需为本次 RTT 功能更新 Nano 或固件。

- 绿色：<100 ms；黄色：100–<250 ms；红色：≥250 ms、探测 250 ms 未回复、读数过期或断开。
- 首次等待为黄色；模拟模式为灰色，不显示虚构数值。重连清空读数，旧 Pong 不覆盖当前探测；超时后保持红色直到当前探测有效回复。发送停顿 750 ms 时读数过期。
- RTT 包含网络、套接字排队和两端调度，不是单程延迟、遥测年龄或 Nano 到 F103/H7 的串口延迟。颜色仅提示，不授予控制权，也不改变 250 ms / 800 ms 等既有门槛。
- 测量在网络读写线程完成，界面按约 50 ms 既有节拍刷新。待发送控制与停止先于 RTT 探测；GUI 卡住期间无法保证屏幕及时刷新。

RTT 功能的同步范围和历史验证见 [v0.12.0 op-3 网络 RTT](docs/OP3_NETWORK_RTT_2026-11-15.md)。

## 水下 H7 与双机控制

- 水下方向键为前进、后退、左转、右转，按住运行、松开停止全部水下输出；0～100% 整数调节，初值 25%。调到 0% 后再提高必须重新按方向。多方向冲突、移出按键和触摸取消清除旧手势。
- 旧 V6 固件的前进联动前滚刷、运动联动顶升 40% 由该固件执行。新版网关支持普通黑色和蓝色水下机。首次新鲜、兼容的板端回报会选择对应机型，修改选项后需等机型匹配并重新按方向。
- 水面自动任务、人工暂停、连接中断只影响水面控制；水下断线、串口缺席或遥控接管只影响水下。各设备的本机停止互不影响；顶部“两台手动停止”清除两台手动意图，不取消水面自动任务，也不能覆盖 H7 遥控优先权。
- 切页、失焦、退后台、日志导出及退出清除两台手动意图。重新进入控制页或恢复连接不会恢复旧动作。水下日志归入“水下 H7”来源，可独立筛选和随完整日志导出。
- 水下使用独立 WebSocket、收包处理与约 50 ms 后台发送节拍。GUI 意图期限为 250 ms；H7 `report_age_sec` 加上网络回调到当前的本机等待时间必须严格小于 250 ms。水面的 800 ms 遥测门槛不用于水下。
- 每条水下请求携带协议和设备标识；运动还带当前 `control_generation` 和递增 `seq`。连接、控制代次、板端 epoch 或来源变化，权限／反馈失效、发送积压均撤销旧输入。恢复后需新按键，不重放旧指令。板端反馈与软件停止不等于机械已停稳。

机器人 A 支持独立 `under_control` 的 H7 V4（`0x42`），并兼容旧 `h7_under_original_v6`。机器人 B 支持 `h7_under_rs485` 和旧 V6 握手。实际可用性以板端机型、协议、控制代际与新鲜反馈为准。双机巡游时，水下跟随由 Nano 管理。

## 水面功能与操作语义

- 主驱动支持 0～100% 整数 PWM：滑条、±1 微调和 25/50/75% 快捷选择；保留 FRONT/BOTH/BACK 轮组。旧网关回退为 25/50/75 三档。滚刷、第五电推独立设置为 -100～100%，第五电推受机器人许可控制。PWM 不是实测航速。
- 矩形与开放多边清洗的开始、人工暂停／继续、取消；两任务分别配置清洗速度，等待机器人回复和有效回读确认。继续携带原任务编号，等待回复或同一任务的恢复序号递增。故障停机需取消后排障，不能继续；重连会核对唯一活动／暂停任务。
- 压缩栅格地图、实时船体、待发布初始位姿和分段实际历史轨迹；缩放、平移、全图、船体回中及左墙距离。巡游另有独立的计划航线图层。
- 建图、保存快照、保存并结束、确认放弃、地图列表／预览／加载、失败导出重试、卸载当前地图和确认删除。当前地图需先卸载；待导出快照按名称与快照编号精确删除，区分同名已发布地图。地图文件保存在 Nano，App 不下载 pbstream。
- 诊断日志支持来源筛选、关键词搜索、展开原始详情与完整文本导出；本地保留最近 2000 条，网关可补读的历史受其保留上限约束。

水面松开方向键只停止主驱动；“水面手动停止”清除全部水面手动意图，自动任务使用自动任务页的“暂停任务”或“取消任务”。新网关不显示独立“停止任务”按钮；旧网关保留旧入口。触摸取消、移出按键、失焦、退后台、切页、断线或遥测年龄达到 800 ms 时清除水面旧手动意图，恢复后重新按键或开启辅助输出即可。第五电推许可撤销也会清除它的旧意图，恢复许可不会自动恢复旧开关。主驱动调到 0% 会清除方向；再次调高后需重新按方向键，滚刷和第五电推独立。

遥测年龄包括网络回调收包后的等待和网关 `server_queue_ms`，不以解码完成时刻刷新，不直接相减 Nano 与平板墙钟。手动输入由专用后台发送器按约 50 ms 节拍发送，界面只更新当前意图快照与刷新时间；无输出时不持续发 STOP 占用控制端。序号由发送器生成，断线不重放旧运动或离散命令。

界面意图快照达到 250 ms 未刷新时，后台撤销并锁住旧意图；界面恢复后新按键即可继续，刷新旧快照不会复活旧动作。失焦、触摸取消、切页、退后台、日志导出和离散操作均撤销后台意图；重连需完成握手并重新操作。这个 250 ms 期限用于约束后台使用旧意图，不改变 App 800 ms 遥测门槛、网关默认 250 ms 手动输入看门狗或串口桥默认 250 ms 指令有效期。

新协议还检查下位机控制反馈：CTRL/ACK 累计年龄均需小于 400 ms，串口已连接、Nano 控制源、READY/ACTIVE、已解锁且结果 OK。串口连接标识、控制源或 epoch 改变会停止并清除旧动作。新版网关要求控制恢复后先收到中性输入；App 在下一次明确操作时自动先发中性帧，再按发送节拍发送新意图，观察状态本身不占用控制端。

发送 `manual_input`、`manual_stop` 或任务暂停/停止/取消时，若发现仍有待发送积压则立即断开，防止旧帧继续滞留；同步断连回调前先清除本地手动意图，避免旧状态覆盖断开状态。取消连接无法撤回已发到系统或网络中的字节，重连后仍需核对机器人任务状态。

自动任务可能在 App 断线后继续。新版人工暂停保留路线、覆盖记录、墙段、换边目标和提速设置，仍占用任务，禁止手动、另一任务、位姿重设、换图及提速修改。恢复以机器人 `can_resume` 和原始阻断原因判定；位姿漂移、控制源或会话改变等可能使断点失效。只支持控制器持续运行期间的内存断点，旧网关仍需取消后重新开始。

操作超时表示结果待确认，不表示未执行；断线不自动重发继续、删除或其他写命令。取消响应不明超过 5 秒时可再次明确请求取消；其他待确认提示在核对机器人状态后清除。路线执行结束与覆盖完整分别显示，软件暂停或取消反馈不代表船体物理停稳。

地图库“卸载当前地图／返回待机”结束当前定位并清空底图、位姿及轨迹，保留文件；“删除所选地图”需二次确认，允许删除残缺文件和有有效编号的待导出快照。清洗运行、人工暂停、故障未取消或操作待确认时禁止写操作。删除失败也会刷新列表，不能把错误回复当作文件一定未变化。

## 机器人端与兼容性

全功能需要受管入口，独立网关不提供建图与地图管理：

```bash
ros2 launch f1_operator_gateway operator_system.launch.py \
  workspace_root:=/home/nvidia/surface_ws bind_address:=0.0.0.0
```

按上游默认关闭硬件输出进行联调。机器人 A 的室外建图还需要配套的接口、雷达驱动、水域建图、定位、巡游和网关服务。旧 PAVO2 驱动不发布保留原始无回波信息的 `/pavo2_scan/water`。平板安装不会部署或重启 Nano，现场请按 [Nano 部署说明](https://github.com/YYYKblue/surface_robot/blob/4d4a778566b1cb9d36299fbba9edc9722bcb17a5/DEPLOY_NANO.md)核对软件版本。

新版接收 `indexed8_zlib` 地图和独立 `tracks`、`diagnostics`，同时兼容旧 JSON 栅格、内嵌轨迹及诊断。清洗速度仅在网关声明 `cleaning_speed_v1` 且控制器回报有效时可设置；旧 `forward_boost` 布尔协议保留兼容代码与契约验证，当前清洗页使用数值入口。早期协议升级和验证见 [op-2 适配记录](docs/OP2_UPGRADE_2026-11-11.md)。

暂停续跑、删除和卸载分别通过 `task_resume`、`map_delete`、`map_unload` 能力协商。需要部署配套 Nano 网关及清洗控制器；本轮这些新增功能不要求改变 F103 协议。360° 雷达和定位参数的更新属于机器人端，不由 APK 修改。详见 [v0.10.0 适配记录](docs/OP2_TASK_MAP_UPGRADE_2026-11-11.md)。

连续输出通过 `continuous_drive_percent_v1` 协商，并动态核对遥测 `drive_output` 的 `min=0/max=100/step=1/firmware_protocol_version=3/available=true`。声明新能力却缺少有效数据或固件未就绪时禁止手动输出；未声明能力的旧网关保留三档。完整功能需要相应 Nano 网关/串口桥与 F103 v3 固件，更新 APK 不会更新机器人或下位机。

v3 的 25/50/75% 对应相对中位 PWM 偏移 100/200/300 μs，100% 对应 400 μs；物理遥控器仍用旧三档的 125/250/375 μs 标度，不能把相同数字视为相同输出。界面分别显示 App 请求和新鲜 F103 回报，RC 回报标为独立档位。手动页调速不修改自动任务参数。

“定位已稳定”不等于所选任务可启动：以该任务的 `can_start` 和原始阻断原因为准。稳定版修复了 Nano 受管启动时空控制器配置的继承问题，需部署相应 ROS 版本；更新 APK 无法替代该修复。

## 构建与检查

环境：JDK 17、Android SDK Platform 36、Build Tools 35.0.0、Gradle 8.13、AGP 8.13.2、Kotlin 2.3.20；min API 26，target API 36。设置 `ANDROID_HOME`，或在未入库的 `local.properties` 中设置 `sdk.dir`。

```powershell
.\gradlew.bat assembleDebug testDebugUnitTest lintDebug
```

首次构建需访问 Gradle、Google Maven 与 Maven Central。报告位置：

- 单元测试：`app/build/reports/tests/testDebugUnitTest/index.html`
- Lint：`app/build/reports/lint-results-debug.html`

协议检查和回放数据生成使用上游纯 Python 实现，不启动 ROS 或硬件：

```powershell
git clone --branch feature/RTK --single-branch https://github.com/YYYKblue/surface_robot.git reference/surface_robot_RTK
git -C reference/surface_robot_RTK checkout 4d4a778566b1cb9d36299fbba9edc9722bcb17a5
python tools/check_gateway_contract.py --reference reference/surface_robot_RTK --forward-boost --continuous-drive --task-map-management --cleaning-speed --captured app/build/reports/contracts/patrol-wire.json
python tools/check_gateway_contract.py --reference reference/surface_robot_RTK --captured app/build/reports/contracts/water-map-wire.json
python tools/check_gateway_contract.py --reference reference/surface_robot_RTK --captured app/build/reports/contracts/on-demand-wire.json
python tools/check_gateway_contract.py --reference reference/surface_robot_RTK --captured app/build/reports/contracts/map-management-wire.json
python tools/check_gateway_contract.py --reference reference/surface_robot_RTK --captured app/build/reports/contracts/resume-wire.json
python tools/check_underwater_contract.py --reference reference/surface_robot_RTK --captured app/build/reports/contracts/underwater-v4-wire.json
```

`WaterRuntimeReplayTest` 使用 `app/src/test/resources/water-runtime-*.jsonl.gz` 中的两组入站消息。它们取自[上游受管会话测试](https://github.com/YYYKblue/surface_robot/blob/4d4a778566b1cb9d36299fbba9edc9722bcb17a5/src/f1_operator_gateway/test/test_water_runtime_ros.py)，使用合成传感器并关闭硬件输出，临时目录前缀已统一。运行 Android 单元测试即可离线回放，覆盖室内无卫星输入、湖心无回波、快照预览与重载、定位、巡游启停和断点继续。

以下补充检查分别依赖历史参考目录。

```powershell
python tools/check_gateway_contract.py --reference reference/surface_robot_RTK_20261203 --captured app/build/reports/contracts/legacy-map-wire.json
python tools/check_underwater_contract.py --reference reference/surface_robot_op2_underwater_20261112 --captured app/build/reports/contracts/underwater-wire.json
python tools/generate_stream_fixture.py
python tools/generate_diagnostic_fixture.py
python tools/generate_track_fixture.py
```

水下 V6 检查需要本地的旧版参考仓库。机器人 B 的 H7 Nano 服务源码位于上游独立 ROS 工作空间，当前 RTK 仓库包含 Windows 客户端和协议示例。Android 本机 WebSocket 测试按这些报文验证 `connection_id`、地图会话、规划及双机任务动作。回放生成器默认使用历史 `develop` 参考目录。

## 工程与文档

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
docs/                    审查、部署说明与历史版本记录
```

- [v0.13.0 op-3 四电机清洗速度](docs/OP3_CLEANING_SPEED_2026-11-16.md)
- [v0.12.0 op-3 双连接网络 RTT](docs/OP3_NETWORK_RTT_2026-11-15.md)
- [v0.11.0 水下 H7 与独立双机控制](docs/OP2_UNDERWATER_UPGRADE_2026-11-12.md)
- [v0.10.0 暂停续跑与地图删除／卸载](docs/OP2_TASK_MAP_UPGRADE_2026-11-11.md)
- [v0.9.0 连续主驱动输出与直接手动操作](docs/OP2_UPGRADE_2026-11-11.md)
- [v0.8.0 Windows 优化同步与验证记录](docs/WINDOWS_SYNC_2026-11-10.md)
- [v0.7.0 稳定版差异、部署与验证记录](docs/DEVELOP_REVIEW_2026-11-09.md)
- [版本变更历史](docs/CHANGELOG.md)
- [最初设计方案（历史资料）](ANDROID_APP_PLAN.md)

室外 `indexed8_zlib` 水域图上限为 16,777,216 格，单轴 16,384 格。其余地图上限为 400 万格，单轴 8,192 格。单条文本接收限制为 32 MiB。压缩地图校验尺寸、索引和解压完整性，按最多 2,048 × 2,048 像素分块显示。实际大地图内存和时延仍需真机测量。当前为可信局域网 `ws://` 调试版本，TLS 使用系统证书信任。

本版尚未进行平板真机和实船验收。现场仍需验证 Wi-Fi 时延、地图坐标与船头、触摸/失焦/锁屏、Windows 与 Android 控制权交接、重连停止、输出归零时间和惯性漂移。测试渲染图属于本机软件验证，不是设备截图。
