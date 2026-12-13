# 堆叠移动信号图标

本目录实现状态栏的自定义蜂窝信号和网络制式图标。模块从 SystemUI 的原始 Flow 读取订阅和网络状态，计算四个自定义 slot 的显示内容，再通过宿主的 `StatusBarIconControllerImpl` 提交图标。输入侧的宿主 Flow、VM 字段和协程 scope 继续由 SystemUI 管理。输出侧会创建或更新自定义 slot 的 holder，并设置其可见性。

原生移动图标由 [HideCellularIcon](../statusbar/HideCellularIcon.kt) 按偏好独立控制。它直接根据堆叠功能开关决定是否为此功能隐藏原生图标。

## 代码分工

| 文件 | 职责 |
| --- | --- |
| [StackedMobileIcon.kt](StackedMobileIcon.kt) | 捕获宿主引用，用 `ActiveSession` 管理每轮运行状态，调度渲染准备并更新 slot。 |
| [StackedMobileConfig.kt](StackedMobileConfig.kt) | 从远程偏好集中读取配置。`Behavior` 描述显示规则，`Render` 描述 SVG、字体和布局。 |
| [CellularIconInteractor.kt](CellularIconInteractor.kt) | 收集当前行为配置、飞行模式、默认数据卡和 Wi‑Fi，与两卡快照一起计算四个 slot 的逻辑状态。 |
| [SimConnectionInfo.kt](SimConnectionInfo.kt)、[SignalLevel.kt](SignalLevel.kt) | 保存单张订阅的连接快照和归一化的信号等级。 |
| [CellularIconState.kt](CellularIconState.kt)、[IconStateMappers.kt](IconStateMappers.kt) | 表示隐藏、单卡信号、双卡堆叠和独立制式，构造显示状态及漫游文本。 |
| [CellularIconRenderEngine.kt](CellularIconRenderEngine.kt) | 用一份渲染配置准备 SVG 和字体，把逻辑状态绘制为可由 SystemUI 着色的 `Icon`，并管理绘制缓存。 |

## 宿主绑定

`StackedMobileIcon.onInit()` 在两个构造器上安装模块实例级 Hook。回调先执行原始构造，再保存所需引用。

| 捕获点 | 保存的数据 | 后续用途 |
| --- | --- | --- |
| `MobileUiAdapter` 构造器 | `iconController` | 读取资源和写入自定义 slot。 |
| `MobileIconsViewModel` 构造器 | VM 和构造参数中的协程 scope | 读取 `mobileSubViewModels`、`reuseCache`、飞行模式 Flow 和默认数据订阅 Flow。 |

两个构造回调的到达顺序可以不同。每次捕获和 `onStart()` 都会安排一次 `tryStart()`。功能处于运行状态、两个宿主已齐备、必要的数据源可用时才建立订阅。同一启用周期内，重复收到相同绑定会直接返回。

当前实现维护一套活跃的 controller 和移动 VM。对 SystemUI `17.03.260226.r` 的静态检查确认，`MobileUiAdapter`、`MobileIconsViewModel` 和 `StatusBarIconControllerImpl` 都由同一个 SystemUI 根组件的缓存 provider 提供。各显示器子组件通过根组件复用 adapter。移植到其他 ROM 时，应按目标构建核对这些注入关系。

### 运行会话

每次启用或更换宿主绑定时，`startRuntime()` 创建一个 `ActiveSession`。它持有启用标识、当前 controller 和移动 VM 绑定、配置与订阅列表的收集 Job、SIM 顺序及每卡 pipeline、最新的四个图标状态，以及等待后台准备的渲染配置 `pendingConfig`。绑定更换时，先停止旧会话，再建立新会话。

捕获的宿主引用和 `configFlow` 由 hooker 保留，供普通停用后的重新启动使用。已准备的渲染器也由 hooker 持有，方便同一模块代复用素材。绘制时从 controller 读取当前 Context，后台准备素材时使用任务局部的 `applicationContext`。

## 从原始 Flow 到四个 slot

1. **偏好输入。** `checkState()` 在初始化和受关注的偏好变化时重读整份配置，写入模块自己的 `configFlow`。功能开关同时交给 `BaseHooker` 管理运行状态。Interactor 使用 `Behavior`，渲染调度使用 `Render`，因此只改绘制参数也可以触发重绘。
2. **订阅顺序和 VM 身份。** `mobileSubViewModels` 提供当前有序的订阅列表，模块取前两项。用 `subId` 从宿主的 `reuseCache` 取 `Triple`，第三项是 `MiuiMobileIconVMImpl`。卡移除，或同一 `subId` 对应的 VM 身份变化时，旧 pipeline 会停止。这里的 SIM1、SIM2 指列表中的位置，`subId` 是订阅 ID。
3. **每卡状态。** `SimPipelineCache` 直接收集 MIUI VM 的 `showName` 和原 Interactor 的 `getSignalLevelIcon()`、`isDataConnected()`、`isInService()`、`isRoaming()`。它把最新值组合为 `SimConnectionInfo`。缺卡或信号尚无首值时用 `ABSENT`，收到模型为空、类型不匹配或未入网时用 `NO_SERVICE`。普通蜂窝信号使用 `level` 和 `numberOfLevels` 归一化到 0–4。
4. **全局状态。** Interactor 直接收集原始飞行模式和默认数据卡 Flow。Wi‑Fi 选第一张当前订阅的 `wifiAvailable`，拿不到时尝试第二张，两张都没有则按不可用处理。换源时取消旧收集。这版宿主的 `wifiAvailable` 是基于默认连接的 `wifi.isDefault` 派生的 `WhileSubscribed` StateFlow，重新收集会拉起它的上游。
5. **计算和提交。** Interactor 收到行为配置、飞行模式和默认数据卡首值后，用同一份输入计算四个状态。它按完整的 `Icons` 值去重。Hook 收到更新后，用当前渲染器生成图标。只有成功写入指定 slot 后才将其设为可见。

| Slot | 输出规则 |
| --- | --- |
| `stacked_mobile_icon` | 有两张卡时显示堆叠信号，只有一张卡时显示单卡信号。双卡小制式按默认数据订阅取值。 |
| `stacked_mobile_type` | 显示默认数据订阅的独立制式，并应用 Wi‑Fi 和数据断开的隐藏偏好。 |
| `single_mobile_sim1` | 根据单卡 slot 偏好显示订阅列表第一项。 |
| `single_mobile_sim2` | 根据单卡 slot 偏好显示订阅列表第二项。 |

进入飞行模式时，四个逻辑状态都变为 `None`。缺卡或对应显示偏好关闭时，相应 slot 会隐藏。制式名称为空时会隐藏独立制式 slot，信号图标仍可显示。无服务的卡可以显示无服务信号图案。`SignalIconModel$CellularTypeIconModel$Cellular` 是此 APK 使用的蜂窝模型类型。

## 渲染准备和缓存

`configureRenderer()` 比较当前渲染器和待准备的配置。配置变化时，通过 `HostExecutor` 在后台创建新的 `CellularIconRenderEngine`，加载选定的内置或远程 SVG、文字锚点和字体。远程文件在任务内读取并关闭。自定义 SVG 无法生成图案时，会尝试同类型的内置 HyperOS 素材。

每个渲染器对应一份 `Render` 配置。配置相同且已有渲染器时直接复用。后台任务完成后，主线程检查发起任务的会话是否仍然有效，以及当前配置是否匹配，再用结果替换渲染器并读取该会话最新的 `Icons` 重画四个 slot。这样信号数值保持相同也能应用新样式。准备期间已有成功渲染器可以继续工作，准备失败时也会保留它。

| 缓存层 | 内容 | 失效时机 |
| --- | --- | --- |
| 素材 | SVG `Picture`、文字锚点、字体 | 新渲染器替换旧实例，或当前模块代销毁。 |
| 光栅 | 信号位图、小制式文字位图、独立制式 Icon | 普通停用、渲染器替换，或取图时发现 DPI、密度、图标高度变化。 |
| 成品 | 按 `CellularIconState` 和布局方向缓存的最终 Icon | 光栅缓存清理时一并清理。 |

`getIcon()` 在主线程使用 controller 当前的资源计算尺寸和方向。系统调整显示大小或 RTL 后，下次图标刷新时读取新值。模块内调整 SVG、字体或间距会主动安排重绘。同名 SVG 覆盖能否触发重绘，取决于现有的偏好通知是否产生配置变化。

## 启停和热重载

| 阶段 | 本模块的动作 |
| --- | --- |
| `onInit` | 注册偏好观察和两个构造 Hook，首次绑定需要的引用可在功能关闭时捕获。 |
| `onStart` | 在主线程尝试绑定现有宿主，创建 `ActiveSession` 和 Interactor 的本轮 `Run`，开始收集配置和订阅列表，再按列表建立 SIM pipeline。 |
| `onStop` | 解除当前会话，取消它的预加载、配置收集、全局及每卡收集，并隐藏四个自定义 slot。保留捕获的宿主引用及可复用素材，供同一模块代再次开启。 |
| `onSaveReloadState` | 保存 controller、移动 VM 和 scope。 |
| `onRestoreReloadState` | 新一代恢复这些宿主引用，随后用当前偏好建立新的配置和运行状态。 |
| `onReloadReady` | 已开启时尝试使用恢复的宿主启动。尚未建立运行绑定时，隐藏可能由旧一代留下的自定义 slot。 |
| `onDispose` | 清除捕获引用，清理这一代的运行状态并释放渲染器。 |

宿主 scope 只用于创建模块自己的收集 Job。停用只取消这些 Job。SystemUI 的 scope 和原始 Flow 继续由宿主管理。热重载快照只交接宿主引用，`ActiveSession`、`configFlow`、Interactor 的 `Run`、每卡 cache 和渲染器都由新一代重建。SystemUI 进程从头启动时，走构造 Hook 的冷启动路径。

## 回调归属和排查

宿主引用可以从构造回调到达，配置读取也可能来自偏好回调。会话状态、SIM 快照更新、光栅缓存和 slot 写入统一在主线程。后台准备任务只构建尚未发布的渲染器。Hook 的回调使用 `isCurrentSession()` 同时核对会话实例和启用标识。Interactor 用当前 `Run` 的身份过滤旧回调，每卡回调还检查 pipeline 是否仍属于当前会话。配置准备任务也通过 `HostExecutor` 的固定标签替换旧任务。

| 表现 | 优先查看 |
| --- | --- |
| 开关打开后一直没有自定义图标 | 检查两个构造 Hook 是否捕获成功，`startRuntime()` 是否读到了全部必要的反射字段和首值，再检查渲染准备与 holder 提交日志。 |
| 有卡但一直显示无服务 | 检查目标 APK 的蜂窝模型二进制类名、`level` 和 `numberOfLevels` 字段，以及 `isInService()` 的状态。 |
| 插拔卡后卡序或制式异常 | 对照 `mobileSubViewModels` 的列表顺序、`reuseCache` 中的 VM 身份和默认数据 `subId`。 |
| 风格变化只在信号变化后出现 | 检查对应偏好是否在 `observedPreferences` 中，以及新渲染器提交后有没有用最新 `Icons` 调用 `refreshIcons()`。 |
| 关闭后仍能看到自定义图标 | 检查 `stopRuntime()` 的清理、待提交的主线程回调及其启用标识。原生图标的行为查看 `HideCellularIcon` 的偏好状态。 |
