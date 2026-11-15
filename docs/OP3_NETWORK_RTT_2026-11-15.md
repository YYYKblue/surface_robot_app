# v0.12.0 op-3 网络 RTT 同步

日期：2026-11-15。Android 版本码 12。

上游固定基线：[surface_robot/feature/op-3，e72bf4ea2634090e764dea3c044b58f1bdd72ec6](https://github.com/YYYKblue/surface_robot/commit/e72bf4ea2634090e764dea3c044b58f1bdd72ec6)。相对上一版 `fedb6a1768962f8dd7570c4500cf03330718a26e` 只有一个提交，改动为 Windows RTT 实现、界面、测试及文档；水面网关、水下服务和固件运行代码未变。

依据：[Windows 延迟定义](https://github.com/YYYKblue/surface_robot/blob/e72bf4ea2634090e764dea3c044b58f1bdd72ec6/operator_app/README.md#windows--nano-网络延迟)、[测量状态机](https://github.com/YYYKblue/surface_robot/blob/e72bf4ea2634090e764dea3c044b58f1bdd72ec6/operator_app/network_latency.py)、[实际连接读写](https://github.com/YYYKblue/surface_robot/blob/e72bf4ea2634090e764dea3c044b58f1bdd72ec6/operator_app/transport.py)。

## 同步行为

| 项目 | Android 行为 |
|---|---|
| 显示位置 | 水面顶部，水下独立控制区；窄窗口沿用响应式布局 |
| 测量 | 各自实际控制 WebSocket 的标准 Ping/Pong，本机单调时钟，不依赖两端对时 |
| 探测与刷新 | 每 500 ms 探测；两区按既有约 50 ms 主线程节拍刷新 |
| 颜色 | <100 ms 绿；100–<250 ms 黄；≥250 ms 红 |
| 无有效值 | 首次等待黄；250 ms 未回复、750 ms 发送停顿或断线红；隐藏旧数值 |
| 丢包与恢复 | 一个待匹配探测；替换后旧回复、重复回复不计；超时持续红至当前有效回复 |
| 重连与模拟 | 重连清空；模拟灰色且不生成 RTT，也不发送网络探测 |
| 控制关系 | 仅提示，不变更权限、遥测年龄、看门狗和动作恢复规则；待发送控制／停止优先 |

RTT 包含网络、套接字排队与两端调度，不是单程延迟、遥测年龄或串口延迟。黄色不保证控制持续可用，红色也不能证明看门狗已触发；仍需查看原有控制状态。界面自身卡顿时无法保证屏幕实时变化。Android 使用未舍入值判断分界，数字显示到 0.1 ms。

Android 网络库的适配来源、许可证与后续升级约束见 [OkHttp RTT 适配说明](OKHTTP_RTT_ADAPTER.md)。没有调整机器人端代码，也没有部署或连接真实机器人。

## 验证

```powershell
.\gradlew.bat assembleDebug testDebugUnitTest lintDebug --offline
python tools/check_gateway_contract.py --reference reference/surface_robot_op3_20261115 --forward-boost --continuous-drive --task-map-management
python tools/check_underwater_contract.py --reference reference/surface_robot_op3_20261115 --captured app/build/reports/contracts/underwater-wire.json
```

| 检查 | 结果 |
|---|---|
| 上游基线 | 交付前再次 `git ls-remote`，`feature/op-3` 仍为 `e72bf4e` |
| 构建与完整回归 | `assembleDebug testDebugUnitTest lintDebug --offline` 通过；43 个测试类、182 项，0 失败／错误／跳过；较 v0.11.0 新增 11 项 |
| RTT 状态边界 | 100 / 250 ms 分界、超时锁存、旧回复与重复回复、重连清零、750 ms 过期、双连接独立与权限不变 |
| 实际 WebSocket | 本机 RFC 6455 对端验证两条连接的标准 Ping/Pong、丢回复／迟到回复、无 GUI 队列运行；慢速未收完消息期间手动输入与停止仍发出 |
| 发送优先级 | 阻塞 writer 期间值过期；释放后已排队控制和停止先发，随后才发 RTT，探测不占应用 `queueSize()` |
| UI | 独立标签状态、超时／断开隐藏旧值、模拟无虚构数值；检查 1024 dp 横屏和 800 dp 竖屏的测试渲染，两台方向盘与停止按钮可操作 |
| 协议兼容 | op-3 水面 31 组静态报文、恢复／取消和地图管理捕获通过；op-2 水面原 31 组通过。水下 7 组静态及两组捕获通过；101 个整数输出接受，46 种非法报文拒绝 |
| Lint | 0 错误、9 警告，未禁用检查或压制警告；包括依赖更新提示、局域网明文配置、备份兼容属性及 KTX 建议 |
| APK | 签名验证通过；`cn.surface.operator`、版本码 12、版本 0.12.0；证书与 v0.11.0 相同，可覆盖升级；许可证已打包 |

本次没有执行上游 Windows 的整套测试，也没有运行 ROS 节点、真实串口或连接机器人；上游文档的 Windows 测试数不计入上述 Android 验证。最终追加许可证资产后再次 `assembleDebug --offline` 成功，Kotlin/Java 编译产物未变化。

## 交付与现场边界

- APK：`dist/SurfaceOperator-0.12.0-debug.apk`。
- 源码：`dist/SurfaceOperator-0.12.0-source.zip`，为本轮工作区源码快照，不含本机 SDK 路径、缓存、参考仓库、日志或签名密钥。
- SHA-256：`dist/SurfaceOperator-0.12.0-SHA256.txt`。
- 测试渲染：`dist/screenshots-v0.12.0/`，非平板实机截图。

已有双机服务自动响应标准 Ping，本次仅更新 APK 即可显示 RTT。水下控制等原功能仍要求此前配套服务和固件。未进行平板真机、现场 Wi-Fi 或实船验收；需现场核对双连接独立延迟、弱网提示、重连及原有触摸和停止行为。本机测试渲染不能代替设备截图或现场测试。
