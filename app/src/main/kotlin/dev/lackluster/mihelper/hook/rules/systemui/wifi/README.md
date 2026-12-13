# 自定义 Wi-Fi 信号图标

本目录通过 SystemUI 的原始 Wi-Fi 网络 Flow 取得信号等级，绘制自定义图标并提交到 `custom_wifi_signal`。宿主负责维护网络状态和协程 scope。模块只收集输入，写入自己的状态栏 slot。

原生 Wi-Fi 图标由 [WifiIcon](../statusbar/WifiIcon.kt) 根据 `CustomWifi.ENABLED` 独立隐藏。自定义素材的准备结果和 slot 的提交状态都不参与原生图标的显隐判断。[StatusBarIconTint](../StatusBarIconTint.kt) 负责给自定义 slot 应用状态栏着色。

## 代码分工

| 文件 | 职责 |
| --- | --- |
| [CustomWifiSignalIcon.kt](CustomWifiSignalIcon.kt) | 捕获宿主、管理运行会话和网络收集、调度渲染准备、更新自定义 slot，并处理动态启停和模块热重载。 |
| [CustomWifiConfig.kt](CustomWifiConfig.kt) | 读取样式、SVG 名称、前景和背景透明度、缩放与左右间距，生成用于渲染的一份配置。 |
| [WifiIconRenderEngine.kt](WifiIconRenderEngine.kt) | 按单份配置准备 SVG 素材，把信号等级映射到填充段数，绘制并缓存状态栏 `Icon`。 |
| [StackedMobileIconUtils.kt](../../../../utils/StackedMobileIconUtils.kt) | 校验 SVG 段 ID、生成各档位的 `Picture`、把 0–4 的信号等级映射到实际段数。 |

## 宿主绑定

`CustomWifiSignalIcon.onInit()` 注册两个构造 Hook。回调先执行原始构造，再捕获模块所需的宿主引用。Hook 随模块实例保留，功能关闭时也能捕获已有宿主。

| 捕获点 | 保存的数据 | 后续用途 |
| --- | --- | --- |
| `WifiUiAdapter` 构造器 | `iconController` | 取得当前资源和更新自定义 slot。 |
| `WifiViewModel` 构造器 | 构造参数中的协程 scope，以及从 `WifiInteractorImpl` 读取的原始 `wifiNetwork` Flow | 用宿主 scope 建立本轮网络收集。 |

两个构造回调和 `onStart()` 都会安排 `tryStart()`。功能处于运行状态、controller 与网络源都可用时，才创建 `ActiveSession`。同一轮启用收到相同绑定时复用已有会话。当前实现只维护一套活跃绑定。SystemUI `17.03.260226.r` 的 Dagger 图中，`WifiUiAdapter` 与 `WifiViewModel` 都由同一个 SystemUI 根组件的缓存 provider 提供。适配其他 ROM 时应核对其宿主作用域和构造参数。

`ActiveSession` 持有本轮启用标识、controller、网络绑定、收集 Job、最新等级和待准备的渲染配置。绘制时从 controller 取得当前 `Context`，后台读取素材时使用任务局部的 `applicationContext`。

## 从原始 Flow 到图标

旧 `WifiIconInteractor` 的模块侧收集与映射已归入 `CustomWifiSignalIcon`。每轮只收集一次 `WifiInteractorImpl.wifiNetwork`，通过 `ReadonlyStateFlowCompat` 接入宿主 Flow，直接把模型交给 `readSignalLevel()`。样式偏好走独立的渲染路径。

| 宿主模型 | 模块状态 |
| --- | --- |
| `WifiNetworkModel$Active` | 源等级按 `round(level × 4 / 3)` 转成 0–4。 |
| `WifiNetworkModel$CarrierMerged` | 使用 `level` 和 `numberOfLevels`，按 `round(level × 4 / numberOfLevels)` 转成 0–4。字段缺失或总等级小于等于 0 时隐藏。 |
| 其他模型或空值 | 等级为 `null`，隐藏自定义 slot。等级 0 仍可绘制未填充的信号条。 |

网络回调会回到主线程。只有当前会话的回调可以更新最新等级，等级变化时调用 `refreshIcon()`。刷新时，渲染器按 `ceil(等级 × SVG 段数 / 4)` 选择 `Picture`，再按当前尺寸、缩放、方向和间距绘制。

`updateIcon()` 按 slot 查找 tag 为 0 的 holder。holder 缺失时，先用宿主资源 `stat_sys_wifi_signal_0` 创建，再写入生成的 `Icon` 并调用 `handleSet()`。有效图标写入成功后，`refreshIcon()` 将该 slot 设置为可见。

## 渲染准备与缓存

启用开关由 `BaseHooker` 管理。样式、SVG 名称、透明度、缩放和间距变化时，如果会话正在运行，`configureRenderer()` 会在主线程读取当前配置。与已应用的配置相同则复用渲染器，与正在准备的配置相同则继续等待已有任务。

1. **后台准备。** `HostExecutor` 通过 `PRELOAD_CUSTOM_WIFI_SVG` 标签替换旧任务。样式值为 2 时读取远程文件 `stat_sys_custom_wifi_signal.svg`，其余内置样式从模块 assets 读取。SVG 需要连续的 `wifi_1` 到 `wifi_N`，其中 `N` 为 1–4。每次准备生成独立的 `Picture` 集合，所选自定义 SVG 无法生成图案时尝试内置 HyperOS 3 素材。
2. **主线程应用。** 任务返回时检查会话是否仍有效、待处理配置是否匹配，再和当前偏好比较。成功结果替换渲染器，并使用会话中的最新等级补一次重绘。准备失败时记录日志，已有成功渲染器可以继续使用。
3. **绘制与失效。** 每个渲染器绑定一份配置，最终 `Icon` 按填充段数和布局方向缓存。取图时检查 DPI、密度和图标高度，变化时清空成品缓存。系统显示大小或 RTL 的变化会在下一次图标刷新时生效。

导入文件由 [WifiSignalRepository](../../../../app/repository/WifiSignalRepository.kt) 写入远程文件，并更新 `SIGNAL_SVG_NAME` 与样式偏好。名称变化可以触发新的预加载。同样式、同名称的覆盖依赖现有偏好通知，文件内容本身没有单独的版本号。

## 动态启停和模块热重载

| 阶段 | 行为 |
| --- | --- |
| `onInit` | 安装宿主捕获 Hook，注册开关与样式偏好的观察。 |
| `onStart` | 在主线程用现有宿主引用尝试创建运行会话，收集当前网络并准备当前样式。 |
| `onStop` | 让本轮回调失效，取消模块自己的收集 Job 和预加载，隐藏自定义 slot 并清理成品缓存。同一模块代再次开启时可复用配置匹配的 SVG 素材。 |
| `onSaveReloadState` | 保存 controller、宿主 scope 和原始网络 Flow。 |
| `onRestoreReloadState` | 恢复宿主引用。新的会话、收集 Job、信号等级和渲染器由新一代重建。 |
| `onReloadReady` | 开启时从已恢复的引用尝试启动。如果当前尚未建立会话，隐藏可能遗留的自定义 slot。 |
| `onDispose` | 清除捕获的宿主引用，结束会话并释放渲染器。 |

代码只取消模块创建的 Job，SystemUI 的 scope 和网络 Flow 继续由宿主管理。普通启停使用 `BaseHooker` 的启用标识及 `ActiveSession` 的实例身份拦截旧回调。图标写入和已发布的渲染器都在主线程操作，后台任务只构建尚未发布的素材。SystemUI 进程重启时重新走构造 Hook 的冷启动路径。

## 排查入口

| 表现 | 优先查看 |
| --- | --- |
| 开启后一直没有自定义图标 | 两个构造 Hook 有没有捕获 controller 和原始网络源，`startRuntime()` 是否建立会话，以及 `prepare()` 是否成功。 |
| 普通 Wi-Fi 和融合网络表现不同 | 检查模型类型以及 `level`、`numberOfLevels` 字段，确认传入 `readSignalLevel()` 的是预期模型。 |
| 换样式或导入 SVG 后仍显示旧图 | 检查 `observedPreferences`、文件名偏好和 SVG 段 ID，再看新的渲染器是否成功应用。 |
| 关闭或热重载后还有旧图标 | 检查 `onStop()`、`onReloadReady()` 和当前会话的回调校验。原生图标的显示问题单独查看 [WifiIcon](../statusbar/WifiIcon.kt)。 |
