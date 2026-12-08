# 班级巡检（Classroom Inspect）

一个给学校教室做 WiFi 巡检的安卓原生小工具：**连上网络 → 一键测速 → 出结论 → 截图归档 → 导出 zip**。

- 自己测网络：先测延时（TCP），再测连通和下载，全部走国内商业基础设施，不依赖公益节点
- **一键连到本班的 WiFi**（自建选择层，不经过系统面板），连错了会红字提示
- 一键跳到第三方测速 App（如手机管家 → 网络测速）
- 每班一张截图，按日期自动命名，最后一键导出 zip
- Kotlin + Jetpack Compose，单 Activity

**配套文档**（都在工程根目录）：

| 文件 | 什么时候看 |
|---|---|
| `现场使用流程说明.md` | 巡检员出发前 / 现场遇到问题 |
| `核查与美化报告.md` | 想知道"这版为什么这么改"—— 按版本一节一节记的决策与踩坑 |
| `设计建议-周期与WiFi切换.md` | 想改周期/切换交互之前先看，里面是当时权衡过的方案 |
| `单元测试指南.md` | **加功能、改大版本之前**。怎么跑测试、什么能测什么不能测、发版前的清单 |

---

## 一、功能清单

### 班级列表页
- 按年级分组：**高一 / 高二 / 高三**，每个年级默认 16 个班，一行 4 个长方形格子平铺
- **可增删班级**：年级标题右侧「＋」加班；移除走**管理模式**（顶部「管理」进入，或长按任一格子进入），点格子右上角红色 × 再确认（只移出清单，已归档截图不删）
- 班级格子三态：**白底**待巡检 / **浅黄底**已测但没归档 / **浅绿底 + 小勾**已归档完成
- 顶部标题右侧显示**版本号**（`v1.8.4`），下面一行是当天日期和总进度条（已完成/总数），每个年级标题旁显示本年级进度
- **显示教学周号**：设过开学日期后，顶部显示 `2026-12-08 · 第 15 周`；没设置时显示「设置教学周」当入口
- **点顶部那个日期胶囊**（`2026-12-08 · 第 15 周 ▾`）弹月历，翻看历史周：只有「有数据的日期」和「本周」能点，点任意一天切到它所属的**周**
- 月历右侧一列是每一行对应的**教学周号**，正在看的那一周主色加粗
- 历史周为**只读**：顶部换成整条横幅「← 回到本周　正在看 12-01 ~ 12-07 · 只读」，详情页不再出现测试/归档/删除；导出仍然可用（导的就是你在看的那一周）
- 右上角「导出 ZIP」

### 单班级巡检页（三块）

**1. 网络连接**
- 状态点 + 「已连接 / 未连接」+ **当前 WiFi 名称**，右侧「刷新」
- **一键连接直接摊在卡片上**，不藏在弹层后面。连对了的时候卡片里什么按钮都没有；连错了才显示红字 + 「连接本班 WiFi」+「按当前重记」
- 没记录过 SSID 的班，卡片提示「还没有记录本班 WiFi」，并提供「记为本班」；状态行右侧的「系统列表」是兜底（只在没记录过、或一键连接失败时才需要）
- 点「连接本班 WiFi」→ 系统弹一次确认框（Android 硬约束）→ 两三秒连上，卡片状态自动变。这条连接只属于 App，换班或退出自动断开，不改变手机默认网络
- **点「测试 App」那一行的名字**直接打开已选的测试 App（行尾「更换」可以换一个）→ **两级选择**：先选 App，再选它内部界面。像「网络测速」这种藏在手机管家里的功能没有桌面图标，第一步选「手机管家」，第二步选「网络测速」即可；找不到时还能手动输入 `包名/界面名`
- 读 WiFi 名称需要**定位权限 + 定位总开关**两个条件同时满足（Android 把 SSID 当位置信息）。进入页面若「已连接但没权限」会**自动申请一次**；权限有了但定位开关关着，卡片里会说明原因并给出「去开启」直达系统定位设置，返回时自动刷新

**2. 网络测试**
- 一行两列表格：**网络延时 / 下载速度**
- 顺序是固定的：先测延时（裸 TCP 握手），再测连通，最后测下载速度。延时最便宜也最能说明问题，一旦它异常，后面的数字都不必看
- 半圆仪表盘**只作为测试动画**：平时隐藏，点「开始测试」时向下展开，测完自动收起，卡片恢复成紧凑的两行数据
- 显示 **测试时间**（`2026-12-01 17:05 · 第 15 周`），取的是落盘的 `testedAt` 而不是"现在几点"——截图可能过几天才归档，显示当前时间就成了假证据。周次按 `testedAt` 那天算，没设置教学周时不显示
- 自动出结论：**正常 / 不正常**，同时写入巡检记录
- 「重试」重跑一次；「截图归档」**只截这张卡片的数据区**（标题 + 两项数值 + 网络名 + 测试时间 + 结论，不含按钮），自动命名归档

**3. 已归档**
- 标题右侧「上传」→ 系统 Photo Picker 选第三方 App 的测速截图
- 每班只保留一张，重新上传会替换旧的
- 每张图两个操作：**预览** / **删除**。删除需确认，删掉后这个班自动回到未完成
- **没有「完成本间」按钮**：完成状态由「有没有归档截图」决定 —— 归档一张就算完成，删掉就回到未完成。以前「勾完成」和「有图」是两个独立状态，会出现自相矛盾的记录

### 网络测试怎么判

| 指标 | 测试方法 | 参与判定 |
|---|---|---|
| 网络延时 | 直连 204 端点主机的 80 端口，裸 TCP 握手 ×4，取**平均值**（DNS 只解析一次，不计入） | 是（> 400 ms 判不正常） |
| 公网连通 | 小米 / 华为 / vivo 的 204 端点，判「204 + 空 body」 | 是（不通判不正常） |
| 下载速度 | 腾讯云 / 阿里云镜像，Range 下载，10 秒或 20 MB 先到先停 | 是（< 0.5 Mbps 判不正常） |

**为什么延时用裸 TCP 而不是 HTTP**：TCP 握手本身就是一次往返，测得的就是链路 RTT，不受 DNS、TLS、服务端处理时间干扰。Android 上普通 App 发不了 ICMP（要 root），所以这是最接近 `ping` 的做法。门槛从 800 ms 收紧到 400 ms —— 旧值是按 HTTP 往返定的，换成 TCP 之后 800 ms 等于不设门槛；正常应该是个位数到几十毫秒。

**为什么去掉了上传速度**：国内没有免费公开的「接收上传数据」端点（镜像站全是只读），唯一稳定的是 Cloudflare，而它走国际出口，测出来的是学校出口带宽，跟这个班 WiFi 好不好没关系，留着只会误导。手机管家能测出 200 Mbps 是因为它用的是省级运营商节点，数据不出省。

**能识别认证页劫持**：204 端点正常返回空 body；被校园网认证页拦截时会返回 200 + 一大段 HTML，此时提示「被认证页拦截」而不是含糊的「连不上」。这时延时可能照样是几毫秒——「路是通的，卡在认证」和「整条路不通」是两回事。

### WiFi 怎么连

从 API 29 起，`WifiManager.addNetwork()` / `enableNetwork()` 对普通 App 关闭 —— 第三方 App **不能**替用户静默选中并连接一个网络。能用的只有 `WifiNetworkSpecifier`：向系统"申请"一条到指定 SSID 的连接，系统弹一次确认框，用户点「连接」才建立。

这条连接**属于 App**：退出 App 或调 `disconnect()` 就断了，也不会存进系统的 WiFi 列表。对巡检场景是好事 —— 每班 SSID 不同，本来就该走一个断一个，不会在用户手机里塞进 48 条学校网络。

**关键坑：流量必须显式绑定。** `WifiNetworkSpecifier` 建立的是一条绑定到 App 的临时网络，系统默认路由**不会**自动切过去。不绑定的话测的还是上一个班的网 —— 数字看着正常但是错的，这比测不出来更糟。所以 `NetProbe` 的每个网络调用都走 `Network` 对象：

| 原来 | 现在 |
|---|---|
| `InetAddress.getByName(host)` | `network.getAllByName(host)` |
| `Socket()` | `network.socketFactory.createSocket()` |
| `URL(url).openConnection()` | `network.openConnection(url)` |

`Network` 为 null 时全部退回系统默认，行为和以前完全一致（没走一键连接时就是这样）。

**权限分两件事**：读 SSID 要 `ACCESS_FINE_LOCATION`（系统把 SSID 当位置信息，且定位总开关要开）；连 WiFi 在 Android 13+ 要 `NEARBY_WIFI_DEVICES`（"附近的设备"）。两个都得有，缺任何一个都会失败，但报错完全不同，所以提示文案分开写。

### 存储与导出

```
/data/data/com.fieldops.wifiinspect/files/
├── classes.json                             ← 年级/班级清单（可增删，首次由 assets 生成）
└── inspection/
    ├── periods/                             ← 1.7.0 起：一个「天」一个目录
    │   ├── 2026-12-01/
    │   │   ├── manifest.json                ← 那天每个班的状态（唯一数据源）
    │   │   └── G1-01/images/2026-12-01_G1-01.png
    │   └── 2026-12-08/
    │       └── manifest.json
    ├── weeks/2026-W49/                      ← 1.7.0 之前的老结构，只读，等确认后手动删
    ├── room-meta.json                       ← 班级级：每个班该连哪个 WiFi
    └── migration.json                       ← 迁移标记
```

**为什么按天存**：测速结果是某一天产生的，图片文件名也带日期。按周存的话，"周三补测了两个班"和"周一测的"混在一个文件里，还原不出哪天做了什么。

**但界面上的单位是「周」**：一周跑一轮 48 个班，进度得是 43/48 而不是"今天测了几个"。所以 `PeriodAggregator` 每次把本周 7 个天目录合成一个只读视图 —— **只有「天」可写，周是投影**。聚合规则是"每个班取 `testedAt` 最新那条，截图跟着那条走"（不单独取最新图，否则会出现结论是周一的、图是周三的）。
导出 zip 结构（平铺，落到 `Download/WiFiInspect/`）：
```
第15周_2026-12-01.zip
├── manifest.json
├── 2026-12-01_G1-01.png
└── 2026-12-01_G2-03.png
```

zip 文件名：设过教学周是 `第15周_2026-12-01.zip`，没设过是 `2026-12-01.zip`；导的是历史周时用日期区间 `第12周_2026-12-01至2026-12-07.zip`。同名重复导出系统会自动加 `(1)`，不覆盖。

命名规则：`日期_班级ID.扩展名`

- **日期** 是归档当天，`2026-12-01`。放最前面，导出后在文件管理器里天然按时间排序
- **班级 ID** 是 `年级前缀-序号`，如 `G1-01`（高一1班）、`G3-16`（高三16班）。用 ASCII 而不是中文班级名，是因为中文塞进 zip 会乱码，而且「高一1班」「高二1班」清洗后会撞名
- **每班只留一张**：重新归档会删掉该班的旧图。巡检是「以最新为准」，不做历史堆积
- 扩展名保留原图格式（JPEG 不会硬改成 png；测速卡片截图固定存 png）

---

## 二、权限策略

| 权限 | 用途 | 说明 |
|---|---|---|
| `INTERNET` | 网络测试 | 1.3.0 起需要 |
| `ACCESS_NETWORK_STATE` | 判断是否连着 WiFi | 普通权限，安装即授予，不弹窗 |
| `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` | 读 WiFi 名称（SSID） | **运行时权限**，进详情页若「已连接但没权限」自动申请一次。Android 把 SSID 当位置信息，**且必须同时打开系统定位总开关**，否则照样返回 `<unknown ssid>` |
| `NEARBY_WIFI_DEVICES`（Android 13+） | 连接 WiFi | **运行时权限**，targetSdk 33 起没有它调 `requestNetwork` 会抛 `SecurityException`。带 `usesPermissionFlags="neverForLocation"`，声明不用 WiFi 信息推算位置（权限框文案更贴切）。在弹层里点「连接」时才申请 |
| `WRITE_EXTERNAL_STORAGE` | 导出 zip 到下载目录 | **仅 Android 9 及以下需要**（`maxSdkVersion=28`），Android 10+ 走 MediaStore 免权限 |
| — | 选图 | 系统 Photo Picker，**不需要**读相册权限 |
| — | 打开第三方 App / 拉起微信 | 用 `<queries>` 声明可见性，**不需要** `QUERY_ALL_PACKAGES` |

`android:usesCleartextTraffic="true"`：204 探测端点用的是明文 HTTP（少一次 TLS 握手，测的是「能不能出去」而不是「证书对不对」）。只发送探测请求和测速用的随机数据，不传任何隐私信息。

---

## 三、怎么编译出 APK

- **已经编译好了**：`apk\班级巡检-1.8.4.apk`（6.4 MB，可直接装手机）。
> 改完 `classes.json` 或代码后，双击项目根目录的 `rebuild-apk.bat` 就会重新编译，产物在 `apk\app-release.apk`。

**版本记录**

| 版本 | 变更 |
|---|---|
| 1.8.4 | **切换班级弹层里的格子补上绑定的 SSID**。主页 1.6.1 起第二行就是"这个班绑的 WiFi"，弹层里却只写「已完成 / 待归档 / 待巡检」—— 同一个班两处不一样，先看到的人以为其中一处坏了。更要紧的是漏了一个排查入口：**绑错的表现就是"某班网名不是这个班的"**，弹层里一次能看到 48 个班的绑定值，错的扫一眼就露出来。顺带把这条规则抽成 `TileLabeling`（两处各写一遍才是不一致的根因），并补 7 个用例 |
| 1.8.3 | **整体优化与测试**（不加功能）：lint 从 2 errors + 6 warnings 打到 `No issues found.`；补 **22 个单元测试**（ISO 周算法含逐日 1095 天自洽检查、教学周、班级排序）；删掉 4 处死代码（`WeekUtil.overrideWeek` 系列、`switchWeek`、`disconnectRoomWifi`、`existingPeriods`/`periodSizeBytes`）；`collectAsState` → `collectAsStateWithLifecycle`；时间格式化改 `DateTimeFormatter` 常量（原来每次重组都 new 一个 `SimpleDateFormat`）；204 探测只读前 8KB body（认证页几百 KB 不该拖住测试）。顺手记下两个坑：中文路径下 Gradle 单元测试的 classpath 全废、`res/` 目录改名后 debug 的 merged_res 会从旧缓存恢复 |
| 1.8.2 | **「测试时间」后面补教学周**（`测试时间 2026-12-08 17:05 · 第 15 周`）。这张卡片是要进归档图的（裁剪到结论行为止），所以周次必须长在这里 —— 学校翻到那张图才知道是第几周测的。周号按 **`testedAt` 那天**算，不是按今天、也不是按正在看的那一周 |
| 1.8.1 | **顶部显示版本号**（`班级巡检 v1.8.1`）。装到手机上之后最常问的是"这台机器是哪个版本"，藏进设置页等于没有。读的是**已安装包**的 `versionName`，不是编译期常量 —— 问"现在装的是哪个版本"就该回答这个 APK 自己的版本 |
| 1.8.0 | **教学周** + 班序修复。教学周存的是「某个周一是第几周」的**锚点**，不是"开学日期" —— 两个入口（按开学日期 / 指定当前周次）写同一条记录，语义是"以最近一次设置为准"；后者是校正用的，学校算第 3 周时自然周可能已过 4 周。日历右侧加一列周号，一行=一周，正在看的那行主色加粗。没设置时**不猜**默认值，主页显示「设置教学周」当入口。顺带修班序：`load()` 按 `seq` 排序 + 默认班号 `max+1`，导致删掉 5 班再加回来会跑到最后一行；改成按班名数字排 + 找最小空缺（`id`/`seq` 仍然不复用，避免新班继承旧班截图） |
| 1.7.0 | **周期化的界面部分**：顶部日期变成可点的胶囊，点开是自绘的月历 —— 只有「有数据的日期」和「本周」能点，点任意一天都切到它所属的**周**（现场一周跑一轮、一天跑完，选"哪天"有歧义）。历史周**只读**：列表页顶部换成整条横幅「← 回到本周」，详情页的「开始测试 / 重试 / 截图归档 / 上传 / 删除」整排不画（不是灰按钮，灰了会以为卡住），`requireWritable()` 在 ViewModel 再拦一道。导出仍可用，导的就是你正在看的那一周，历史周的文件名用日期区间 `2026-12-01至2026-12-07.zip`。顺带修掉两个潜伏 bug：`checkDateRollover` 会把历史周踢回本周（原来比 `state.week`，那个值以前恒等于本周）、测速途中切周会把本周数据画在历史周标题下 |
| 1.6.5 | **落盘粒度从「周」改成「天」**（周期化的存储部分，界面上看不出变化）：`weeks/2026-W49/` → `periods/2026-12-08/`。新增 `PeriodAggregator`（本周 7 个天目录 → 只读聚合视图，每班取 `testedAt` 最新那条、截图跟着记录走）和 `PeriodMigrator`（按 `testedAt` 把老周目录拆到各天，**copy 不 move**，老目录一个字节不动）。写入永远落到「今天」，读取一律走聚合 —— 这样"周一测的班周二打开还在"。顺带把 ISO 周算法收进 `WeekUtil` 一份，`PeriodAggregator` / `PeriodMigrator` 都调它，避免两套实现漂移 |
| 1.6.4 | **「打开测试 App」按钮删掉**：一行 13sp 的名字直接可点（改完是正文色 + Medium，行尾一个 ↗ 暗示"跳到外部 App"），未选时整行显示主色的「＋ 选择测试 App」。原来一个 38dp 全宽按钮 + 一行说明，一个低频动作占两行高度；现在压成一行，卡片短了 48dp |
| 1.6.3 | **WiFi 一键连接从弹层搬进卡片**：1.6.2 要先点「切换 WiFi」弹半屏才能连，多一次点击。现在「网络连接」卡片自己就是入口 —— 连对了什么都不显示，连错了就地给红字 + 「连接本班 WiFi」，中招就点一下，不用再进二级层。系统 WiFi 面板退成状态行右侧一个「系统列表」小链接，只在没记录过 SSID 或一键连接失败时用。**「切换 WiFi」按钮删掉**。同时把 `expectedSsid` 从周期记录提到班级级（`files/inspection/room-meta.json`）—— 它是班级属性，不属于某一周，为下一步按天落盘做准备 |
| 1.6.2 | **自建 WiFi 选择层 + 一键连本班**：系统面板（`Settings.Panel.ACTION_WIFI`）改不了标题和密度，48 个班的 SSID 混在整栋楼的热点里只能肉眼找，所以自己做了一个 `ModalBottomSheet` —— 最上面直接是本班目标 SSID + 一个「连接」按钮，没记录过的班给「把当前 X 记为本班」，底部留系统列表兜底。连接走 `WifiNetworkSpecifier`（API 29 起 `addNetwork` 对普通 App 关闭，这是唯一可行的路），系统会弹一次确认框；这条连接属于 App，退出或换班自动断开，不污染用户的 WiFi 列表。**`NetProbe` 全量改造为绑定 `Network`** —— specifier 连接不会自动成为默认路由，不绑定就会测成上一个班的网（数字正常但错的）。补 `NEARBY_WIFI_DEVICES` 权限（13+ 连 WiFi 要它，和读 SSID 的定位权限是两件事） |
| 1.6.1 | **切班弹层定位**：打开时把当前班滚到可视区中间（`scrollToItem` + 回退半个视口），顶部另加一行「当前：高一 1 班」兜底；选中态从描边改成**反白**（主色底 + onPrimary 字）；**班级格子第二行改显示该班 WiFi 名**（`expectedSsid`，未记录时退回状态文字），与当前连接一致时用主色标出 |
| 1.6.0 | **详情页可直接切班**：点顶部大号班级名、或网络测试卡片标题行右侧的「学校 · 班级」，弹出底部班级选择层（48 格平铺、三态配色、当前班主色描边），底部还有「下一个未完成」一键接着走，不用退回主页再点一次；**记住每个班该连的 WiFi**：首次测速成功时把当时的 SSID 写进记录（`expectedSsid`，只在为空时写，避免在错班测一次就污染），之后进班发现当前 SSID 与期望不一致，卡片直接红字提示并提供「切换 WiFi」「按当前重记」；「打开 WiFi 列表」在 Android 10+ 改用 `Settings.Panel.ACTION_WIFI` 悬浮半屏面板，选完网络直接回到 App，不用跳整个设置页 |
| 1.5.6 | **导出后直接拉起微信发送**：`ACTION_SEND` + zip 的 `content://` Uri，指定 `com.tencent.mm` 直连微信「发送给朋友」，选完聊天即发出；没装微信或微信不认这个 MIME 时退回系统分享面板。清单加 `<queries><package com.tencent.mm>`，否则 Android 11+ 因包可见性限制会直接失败。`EXTRA_STREAM` 之外同时给 `ClipData`，否则部分接收方拿到的授权不完整、读出来是空文件；**zip 改用日期命名** `2026-12-01.zip`（原来 `巡检数据_2026-W49_20261207-134501.zip` 太长，微信里显示不下）；顺带删掉因此没人用的 `WeekUtil.timestamp()` |
| 1.5.5 | **导出结构改平铺**：`G1-01/images/2026-12-01_G1-01.png` → `2026-12-01_G1-01.png`，每班一张图、文件名自带班级 ID，不用再套两层目录；**导出只认当前班级清单**：磁盘上残留的历史班级（如 1.2.0 之前的 `J101`）不再混进 zip，`manifest.json` 一并过滤（原来 `walkTopDown()` 把整个周目录全打进去了）；**管理模式点空白处也能退出**（点格子本身不会退出，免得手一偏想点 × 结果退出了模式）；**班级格子高度 68→51dp**（缩 1/4，班名 17→15sp、副标题 11→10sp），三个年级基本能一屏看完 |
| 1.5.4 | **归档截图带上学校名**：标题行右侧从「班级 · 日期」改为「弘益高级中学 · 高一 1 班」。日期去掉是因为下面「测试时间」已经是完整日期时间，重复；学校名放在标题行是为了让截图自己说明出处，且标题行本来就在裁剪范围内，不额外占高度。学校名存于 `classes.json` 根节点的 `school` 字段（改校名改 `assets/classes.json` 再编译），重写清单时会保留，不会因为加个班就丢 |
| 1.5.3 | **截图不再带按钮**：裁剪范围改成「标题行 + 数据区 + 结论」，下边界停在结论那一行，归档图里不会再出现「重试 / 截图归档」（1.4.0 的设计意图是只截数据区，1.5.0 抽 `SectionCard` 时范围挂到了整块卡片上，把按钮也框进去了）；**「刷新」位置稳定贴右**：状态行原来有三个 `weight` 元素（状态文字 / 网络名 / 占位 Spacer）在平分剩余宽度，网络名一长链接就跟着漂，改为状态文字取自然宽、网络名独占剩余 |
| 1.5.2 | **补 `ACCESS_WIFI_STATE` 权限** —— 读 WiFi 名字用的 `WifiManager` 一直缺这个声明，`connectionInfo` 抛 `SecurityException` 被静默吞掉，等于两条取 SSID 的路只有一条能用（这是「网络名读不到」的硬伤）；**读不到名字时不再显示那一行**（`WLAN / 未读取网络名` 既占地方又是噪声）；网络测试卡片右上角**班级 + 日期合成一行**，中间用 `·` 分隔；**删掉 4 段解释性长文案**（Android 权限原理、测试 App 的用法、归档规则等），只留可点的动作；**按钮整体缩一档**（主按钮 48→42dp、次级 50→40dp、权限按钮 40→34dp、行内链接 12→8dp 内边距） |
| 1.5.1 | 二轮核查（专查 1.5.0 重构带出的回归）：**修回丢掉的日期**（网络测试卡片右上角恢复「班级 + 日期」两行）；**修好截图完整性校验**（原先拿窗口坐标和 View 高度比，有状态栏时误判为完整，等于校验失效，改为先换算局部坐标；失败时弹 Toast 说明原因）；**204 探测最坏 60 秒缩到 20 秒**（端点增至 4 个后 `PROBE_SAMPLES` 3→1，延时已由独立 TCP 探测负责）；**网络连接卡片不再挤成一行**（状态行只留状态+名字+刷新，权限/定位改独立按钮行）。另加列表页三态图例、取消测试加回执 |
| 1.5.0 | 核查与美化：修复详情页底部被导航栏压住（删底部栏后漏了避让）；截图前先滚动卡片并校验完整可见，避免截到半截图；延时与连通补 HTTPS 兜底（只放行 443 的网络不再被误判断网）；`InspectionStore` 写方法加同步，避免归档/删图/测速并发覆盖；跨零点自动重载日期。界面：三块卡片统一外壳（`SectionCard`）、字号层级重排（指标值 15→18sp、主数字 30→40sp）、表盘量程自适应、测速可取消、列表改三态配色、触控区补到 44dp、进度条加动画、深色模式描边加深 |
| 1.4.2 | 班级删除从「长按即删」改为**管理模式**（长按只进模式，删除要点格子右上角 ×），根治长按抬手误确认；完成状态改为由「有没有归档截图」推导，去掉底部「完成本间」按钮；「已归档」每张图增加**删除**，删掉即回到未完成 |
| 1.4.1 | 网络测试卡片新增**测试时间**（取落盘的 `testedAt`，形如 `2026-12-01 17:05`）；WiFi 名称读取改为双路径（`ConnectivityManager.transportInfo` 优先、`WifiManager.connectionInfo` 兜底），并区分「没权限」和「定位开关没开」两种失败原因，进页面自动申请权限、给出「去开启」直达系统设置、返回时自动刷新 |
| 1.4.0 | 去掉上传速度（测的是国际出口，不是班级 WiFi）；延时改为独立的裸 TCP 测量并放到最前面，门槛 800→400 ms；表盘改为「仅测试时出现」的展开收起动画；截图只截网络测试卡片的数据区，不再整屏；界面上「周次」全部换成日期（`2026-12-01`）；班级名统一成「高一 1 班」的写法 |
| 1.3.0 | 新增网络测试：延时 / 下载 / 上传三项，仪表盘实时显示，自动出「正常/不正常」结论。归档模型简化为每班一张、按日期命名（`2026-12-01_G1-01.png`），上传入口移到「已归档」标题右侧。快捷操作改为显示当前 WiFi 名称。结论从 5 档收敛到 2 档 |
| 1.2.1 | 班级格子从一行 3 个改为一行 4 个长方形块（高度 98dp → 62dp），状态与截图数合并为一行副标题，窄屏下不换行 |
| 1.2.0 | 组织单位从「楼层 + 教室号」改为「年级 + 班级」：高一/高二/高三 各默认 16 个班，支持在 App 内增删班级；应用名改为「班级巡检」；文件名改用 ASCII 班级 ID（如 `G1-01`） |
| 1.1.0 | 「打开测试 App」改为两级选择（先选 App，再选其内部界面），支持手动输入 `包名/界面名`，解决「网络测速」这类无桌面图标的内部功能无法直达的问题 |
| 1.0.0 | 首个版本 |

### 方式 A：命令行（本机已装好工具链，推荐）

工具链位置：

| 组件 | 路径 |
|---|---|
| JDK 17 | `C:\android-toolchain\jdk-17.0.21.1+2` |
| Android SDK | `C:\android-toolchain\android-sdk`（platform 35 / build-tools 35.0.0 + 34.0.0 / platform-tools） |
| Gradle 8.9 | `C:\android-toolchain\gradle-8.9` |

在 Git Bash 里执行：

```bash
export JAVA_HOME=/c/android-toolchain/jdk-17.0.21.1+2
export ANDROID_HOME=/c/android-toolchain/android-sdk
cd "/f/网络巡查/WifiRoomInspect"
/c/android-toolchain/gradle-8.9/bin/gradle assembleRelease --no-daemon
```

产物：`app/build/outputs/apk/release/app-release.apk`

**发布到 GitHub Releases**（仓库里不存 APK，见 `.gitignore`；分发走 [Releases](https://github.com/OblivionCH/WifiRoomInspect/releases)）：

```bash
# 建 release 并附上 APK。文件名后面 # 是上传后的名字 —— 见下面的说明
gh release create 1.8.4 "apk/班级巡检-1.8.4.apk#ClassroomInspect-1.8.4.apk" \
  --title "班级巡检 1.8.4" --notes-file 发版说明.md

# release 已经建好了，只补/换附件
gh release upload 1.8.4 "apk/班级巡检-1.8.4.apk#ClassroomInspect-1.8.4.apk" --clobber
```

tag 用版本号、不加 `v`（跟已有的 `1.8.4` 保持一致）。`--notes-file` 可以用 `核查与美化报告.md` 对应章节的摘要，或者直接 `--notes "一句话"`，之后到网页上补。

> **附件名必须是英文**：GitHub 会把附件名的中文**整段剥掉** —— `班级巡检-1.8.4.apk` 传上去会变成 `-1.8.4.apk`。所以用 `路径#英文名` 的写法给个英文 label，正文里说明中文名。

**自检：双击 `run-tests.bat`**（= lint + 全部单元测试，比装到手机上试快得多）

```bash
/c/android-toolchain/gradle-8.9/bin/gradle lint --console=plain              # 期望 No issues found.
/c/android-toolchain/gradle-8.9/bin/gradle testDebugUnitTest --console=plain # 期望 0 failed
```

测试类在 `app/src/test/`：`WeekUtilTest`（含逐日 1095 天自洽检查）/ `TermWeekTest` / `ClassOrderTest` / `TileLabelingTest`（主页和切换弹层的格子副标题必须是同一个答案）。

**这两个是硬门槛**：lint 不许有 warning、用例不许有 failed，过了才打包。改功能和发版前该做什么，见 **`单元测试指南.md`**（含"什么能测什么不能测"和发版清单）。

**四个已经踩过的坑，工程里已修好，不用再动：**

1. 工程路径含中文（`F:\网络巡查\`），AGP 默认会直接报错拦下 → `gradle.properties` 里已加 `android.overridePathCheck=true`
2. AGP 会自动去下载 build-tools 34.0.0，国内网络下可能下到损坏的 zip → `app/build.gradle.kts` 里已显式 `buildToolsVersion = "35.0.0"`
3. 中文路径下 **Gradle 传给 Test worker 的 classpath 全部失效**（测试类找不到自己的依赖，报 `ClassNotFoundException` / `NoClassDefFoundError`）→ `app/build.gradle.kts` 末尾的 `tasks.withType<Test>` 会把本工程的 classpath 条目复制到 `%TEMP%/wifiinspect-unit-test/cpN`（纯 ASCII）再替换
4. **动过 `res/` 目录结构**（比如给 `mipmap-*` 改名）之后，debug 变体可能从 build cache 里捞回旧产物，报 `AAPT: error: resource mipmap/ic_launcher not found` → 删掉 `app/build/intermediates/merged_res/debug` 和 `packaged_res/debug`，带 `--no-build-cache` 重跑一次

### 方式 B：Android Studio

1. 装 Android Studio（任一近两年版本），首次启动让它自动下载 SDK
2. `File → Open` 选择 `F:\网络巡查\WifiRoomInspect` 目录
3. 如果提示缺少 Gradle wrapper：在右下角提示里点 **Create Gradle wrapper**，或 `File → Sync Project with Gradle Files` 让 IDE 补齐
4. `Build → Build Bundle(s)/APK(s) → Build APK(s)`
5. 也可以直接连手机点绿色 ▶ 运行

> 工程用的是 AGP 8.7.3 + Kotlin 2.0.21 + Compose BOM 2024.12.01，Android Studio 会提示可升级版本，**点 "Don't remind me" 就行**，不用升。

---

## 四、装到手机上

1. 把 `apk\班级巡检-1.8.4.apk` 用数据线 / 微信文件传输 / 网盘传到手机
2. 手机上点开安装，系统会提示「未知来源应用」——允许一次即可
3. 首次安装会被手机管家提示风险，选择「继续安装」（APK 用的是 Android 调试证书签名，非应用商店包，属正常现象）

也可以命令行装（手机开 USB 调试，连电脑）：

```bash
/c/android-toolchain/android-sdk/platform-tools/adb.exe install -r apk/班级巡检-1.8.4.apk
```

---

## 五、班级清单怎么改

**日常增删直接在 App 里做**：年级标题右侧「＋」加班级；移除点顶部「管理」（或长按任一格子）进入管理模式，点格子右上角 × 确认。改动写进手机上的 `files/classes.json`，不需要重新编译。

**改默认结构**（比如每个年级不是 16 个班、或者年级名不叫高一高二高三）才需要动 `app/src/main/assets/classes.json`，改完重新编译：

```json
{
  "version": 1,
  "grades": [
    { "name": "高一", "prefix": "G1", "count": 16 },
    { "name": "高二", "prefix": "G2", "count": 16 },
    { "name": "高三", "prefix": "G3", "count": 16 }
  ]
}
```

- `name`：年级显示名，会出现在分组标题上
- `prefix`：班级 ID 前缀，决定文件名，如 `G1-01`。**建议改之前想清楚**，改了以后新班级的 ID 和老数据对不上
- `count`：该年级默认铺多少个班（1–99）

> ⚠️ 这个文件只在**首次启动**时被读取一次，用来生成 `files/classes.json`。之后再改 assets 不会生效——要重置清单，得在手机的「应用信息 → 存储 → 清除数据」里清一次，或者在 App 里手动增删。

**增删班级对已归档数据的影响**：

- 删除班级**只移出清单**，`files/inspection/weeks/*/G1-05/` 里的截图和 manifest 记录都还在
- 班级 ID 的序号只增不减，删掉 16 班再加一个班不会复用 `G1-16`，避免新班级继承旧班级的截图

---

## 六、日期与周次

**界面上不再出现周次**，一律显示当天日期 `2026-12-01`（列表页顶部、详情页标题、测速卡片右上角）。

周次仍然存在，但只作为**落盘的目录名**用：`files/inspection/weeks/2026-W49/`。这样做的好处是数据天然按周分桶，一周一个目录，导出时按目录打包；而现场看界面时不需要关心"这是第几周"。

周次按 ISO 周（周一到周日）自动计算。需要补录上周数据时，改 `util/WeekUtil.kt`：

```kotlin
// 手动指定周次，null 表示按日期自动算
private var overrideWeek: String? = null   // 改成 "2026-W48" 即可
```

或者调用 `vm.switchWeek("2026-W48")`（ViewModel 里已预留）。后续做周次选择界面时，接这个口就行。

---

## 七、代码地图

```
app/src/main/java/com/fieldops/wifiinspect/
├── MainActivity.kt              入口，只负责 setContent
├── data/
│   ├── Models.kt                RoomInfo / RoomStatus / ShotRecord / NetSnapshot / RoomRecord / WeekManifest
│   ├── ClassRepository.kt       ★ 年级/班级清单：首次由 assets 生成，之后读写 files/classes.json，负责增删
│   ├── InspectionStore.kt       ★ 文件 IO 核心：复制图片、重命名、manifest 读写、磁盘对账
│   ├── PeriodAggregator.kt      ★ 周聚合：本周 7 个天 manifest → 只读视图（+ 每个班来自哪天）
│   ├── PeriodMigrator.kt        ★ 老数据迁移：weeks/ 按 testedAt 拆到 periods/，copy 不 move
│   ├── RoomMetaStore.kt         班级级元数据（每个班该连哪个 WiFi）
│   ├── ZipExporter.kt           ★ zip 打包 + 写下载目录（MediaStore / 传统路径双分支）
│   ├── NetProbe.kt              ★ 网络探测：TCP 延时 → 204 连通 → Range 下载（全部可绑定到指定 Network）
│   ├── WifiConnector.kt         ★ WiFi 连接：WifiNetworkSpecifier + requestNetwork，连到指定 SSID
│   ├── WifiStateHelper.kt       读当前 WiFi 连接状态与 SSID（含定位权限的降级处理）
│   └── TestAppPrefs.kt          记住第三方测试 App / 界面，列出可启动应用与 Activity
├── ui/
│   ├── AppRoot.kt               页面切换 + Snackbar 统一处理 + 跨零点重载
│   ├── InspectionViewModel.kt   唯一状态持有者，所有 IO 走 Dispatchers.IO
│   ├── RoomListScreen.kt        班级列表（年级分组网格 + 管理模式 + 三态配色）
│   ├── RoomDetailScreen.kt      单班级巡检页
│   ├── ClassPickerSheet.kt      班级快速切换弹层（48 格 + 当前班居中反白）
│   ├── ShareSender.kt           导出后直接拉起微信发送 zip
│   ├── SectionCard.kt           详情页统一卡片容器（三块内容共用，保证标题/内边距一致）
│   ├── NetTestCard.kt           网络测试卡片：两列指标 + 展开收起的表盘 + 按卡片裁剪截图
│   ├── SpeedGauge.kt            半圆仪表盘（Canvas 手绘，六层，量程自适应）
│   ├── Formatters.kt            文件大小/时间格式化、图片降采样解码
│   └── theme/Theme.kt           配色与大字排版
└── util/WeekUtil.kt             ISO 周次、日期、时间戳
```

---

## 八、后续可加的功能（都留了接口）

- 周次选择界面 → 接 `WeekUtil.setWeekOverride` / `InspectionViewModel.switchWeek`
- 截图删除 → 已在 1.4.2 实现（`InspectionStore.deleteShot`，UI 在「已归档」行内）
- 单个班级导出 → `ZipExporter` 参数化到班级级别
- 年级增删 / 重命名 → `ClassRepository` 里加 `addGrade` / `renameGrade`，UI 在年级标题上挂入口
- 飞书/OCR 自动识别 → 与当前归档逻辑解耦，在 `importShot` 成功后挂钩子即可
