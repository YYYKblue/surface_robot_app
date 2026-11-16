# v0.13.0 op-3 沿墙清洗速度同步

日期：2026-11-16。Android 版本码 13。

上游固定基线：[surface_robot/feature/op-3，9b296abf87c17fc9ed9a387ae2cdf290b54031a2](https://github.com/YYYKblue/surface_robot/commit/9b296abf87c17fc9ed9a387ae2cdf290b54031a2)。相对 v0.12.0 的 `e72bf4e` 新增一个提交，主要修改 Windows 清洗速度界面、ROS 设置服务、网关协议和沿墙辅助幅度；水下控制与网络 RTT 无运行代码改动。

依据：[协议解码](https://github.com/YYYKblue/surface_robot/blob/9b296abf87c17fc9ed9a387ae2cdf290b54031a2/src/f1_operator_gateway/operator_gateway/protocol.py)、[网关设置确认](https://github.com/YYYKblue/surface_robot/blob/9b296abf87c17fc9ed9a387ae2cdf290b54031a2/src/f1_operator_gateway/operator_gateway/task_control.py)、[控制器映射与沿墙门控](https://github.com/YYYKblue/surface_robot/blob/9b296abf87c17fc9ed9a387ae2cdf290b54031a2/src/f1_pool_cleaning/f1_pool_cleaning/mission.py)、[Windows 操作说明](https://github.com/YYYKblue/surface_robot/blob/9b296abf87c17fc9ed9a387ae2cdf290b54031a2/operator_app/README.md)。

## 协议与操作

网关需声明 `cleaning_speed_v1`，App 发送原始整数，不在发送前映射或量化：

```json
{"op":"task","action":"set_cleaning_speed","task_type":"rectangle","value":75,"request_id":"唯一请求编号"}
```

`task_type` 为 `rectangle` 或 `l`。机器人分别保存两类任务的设置，回读 `cleaning_speed`、`forward_boost_percent`、`forward_boost_enabled`；三者须满足整数 0～100、`(value+1)//2` 和 `value>0`。数字字符串、浮点表示、布尔值、缺失、越界及映射冲突不视为有效设置。

| 原始清洗速度 | 辅助挡位 | 含义 |
|---|---|---|
| 0 | 0 | 关闭四主电机前进辅助 |
| 1、2 | 1 | 最低非零辅助幅度 |
| 50 | 25 | 与原布尔提速启用幅度一致 |
| 75 | 38 | 奇数按上取整映射 |
| 99、100 | 50 | 本功能最高辅助幅度 |

该数值不表示实测航速；主驱动手动调速、水下控制、滚刷和第五电推独立设置不变。纠偏、靠近与换边仍由机器人采用原输出逻辑，Android 不重新计算电机命令。

- 清洗页始终显示数值入口；先加载地图并收到当前任务状态，且 `can_set_cleaning_speed=true` 才可修改。缺少能力时禁用并提示升级，不回退到旧固定挡位开关。
- 滑条拖动只更新草稿，松手提交；±1 可精确调节。草稿、待确认请求与机器人已确认值分开显示。草稿未结束或请求待确认时禁止开始新任务。
- 仅 `IDLE/CANCELLED/STOPPED/COMPLETE` 且机器人许可时可设置；运行、获取控制权和暂停均锁定，继续任务沿用原值。取消／完成保留当前控制器会话的设置，换图或重启默认 0。
- 最终成功回复与请求后的有效回读均到达才解除待确认；不能仅靠相等值确认。匹配任务、地图、运行会话和网关会话；迟到旧状态不得确认新上下文。失败保留实际回读；超时或重连不自动重发。
- 断线、失焦、切页、后台及状态失效撤销草稿；恢复后需要重新编辑。系统触控取消和“取消速度编辑”均撤销滑条手势，切换任务／地图／会话或权限失效后，旧手指继续移动与松开也不能向新上下文提交。未确认写请求沿用诊断页人工核对后清除提示的既有流程。
- 稳定沿墙才辅助，纠偏优先；船中心沿墙投影距墙端 ≤80 cm 后本墙段保持关闭，矩形补洗考虑实际结束点。`forward_boost_active` 只代表指令状态，不代表实测推力或硬件运动。

## 验证

```powershell
.\gradlew.bat assembleDebug testDebugUnitTest lintDebug --offline
python tools/check_gateway_contract.py --reference reference/surface_robot_op3_20261116 --forward-boost --continuous-drive --task-map-management --cleaning-speed --captured app/build/reports/contracts/cleaning-speed-wire.json
python tools/check_underwater_contract.py --reference reference/surface_robot_op3_20261116 --captured app/build/reports/contracts/underwater-wire.json
```

本机测试不连接机器人，不启动 ROS 节点或串口。

| 检查 | 结果 |
|---|---|
| 上游基线 | 交付前 `git ls-remote` 复核，`feature/op-3` 仍为 `9b296ab` |
| Android 完整回归 | `assembleDebug testDebugUnitTest lintDebug --offline` 成功；47 个测试类、199 项，0 失败／错误／跳过；较 v0.12.0 新增 17 项 |
| 上游局部回归 | 真实源码 `test_forward_boost.py` 与 `test_protocol.py` 共 201 项通过；包含数值映射、近端撤销及非法协议输入 |
| 数值与门控 | 两任务各 101 个整数；拒绝数字字符串、浮点、布尔、越界及三字段矛盾；运行／暂停／过期／失权锁定 |
| 请求与回读 | 真实本机 WebSocket 验证原始 75、1 未提前映射；成功回复与有效回读两种顺序、数值不符保持待确认、拒绝、超时、重连不重放及会话隔离 |
| 触控与 UI | 滑条只在结束后提交，系统取消、第二指显式取消、任务切换、权限失效后旧手势不提交；1024×720 dp 横屏和 800×1200 dp 竖屏独立测试与渲染 |
| 模拟 | 延迟确认、两类任务独立、奇数映射、暂停保留／锁定、取消保留、地图重载归零、迟到设置不跨图应用 |
| 水面契约 | 39 条静态报文 + 2 条 Android 真实 WebSocket 捕获通过最新解码器；两任务各 101 值接受、20 种非法新请求拒绝；旧基线原 31 条报文通过。恢复／地图捕获另行通过 |
| 水下契约 | 原 7 条静态报文及两组捕获通过；101 个整数输出接受，46 种非法报文拒绝 |
| Lint | 0 错误、9 条既有警告，未禁用检查或压制警告 |
| APK | `apksigner verify` 通过；包名 `cn.surface.operator`、版本码 13、版本 0.13.0；证书 SHA-256 与 v0.12.0 相同，可覆盖升级 |

上述上游 201 项不计入 Android 测试数量，没有执行完整上游 Windows 或 ROS 测试套件。首轮回归发现新增 UI 测试的循环预期与窗口尺寸设置问题，修正为逐轮回读断言和独立横竖屏配置；第二触点采用独立指针编号注入，最终全套回归全部通过。

## 交付与现场边界

- APK：`dist/SurfaceOperator-0.13.0-debug.apk`。
- 源码：`dist/SurfaceOperator-0.13.0-source.zip`，不包含本机 SDK 路径、缓存、参考仓库、日志或签名密钥。
- SHA-256：`dist/SurfaceOperator-0.13.0-SHA256.txt`。
- 测试渲染：`dist/screenshots-v0.13.0/`，不是平板设备截图。

数值功能要求配套 `f1_interfaces`、`f1_pool_cleaning`、`f1_l_cleaning` 与 `f1_operator_gateway`；APK 不负责部署。上游含特定 Nano 的历史部署记录，本轮未访问该设备核实其当前运行状态。新服务不改变 F103 v3 协议，现有配套固件仍为完整连续输出的前提。

尚未进行平板真机或实船验收。现场需核对两任务独立设置、0/50/75/100 的回读及实际输出、运行和暂停锁定、弱网待确认、重连不重放及 80 cm 撤销／纠偏行为；本机模拟和协议验证不能替代这些检查。
