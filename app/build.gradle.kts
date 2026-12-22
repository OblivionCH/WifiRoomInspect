plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    // Kotlin 2.0 起 Compose 编译器作为独立插件引入，不再使用 composeOptions
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.fieldops.wifiinspect"
    compileSdk = 35
    // 显式指定，避免 AGP 去自动下载其它版本的 build-tools
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.fieldops.wifiinspect"
        minSdk = 26          // Android 8.0+，覆盖绝大多数在用设备
        targetSdk = 35
        // 44 = 1.18.0：① 升级下载走镜像 —— GitHub 直连不稳定时下载 / 读清单按「自定义镜像（若填）→
        //      直连 → 内置镜像 ghfast.top / gh-proxy.com / gh-proxy.org」逐条重试，size + sha256
        //      校验照旧，镜像传坏直接换下一条；更新源弹窗可填自定义镜像前缀。
        //      ② 班级列表按系统返回键回学校列表（不再直接退出 App）。
        //      43 是 1.17.1：修状态图第二处真机问题 —— StatusPoster.awaitLayout 用 withFrameNanos 等帧，
        //      但 viewModelScope 的 Dispatchers.Main 不带 MonotonicFrameClock，必抛异常被包成
        //      「绘制状态图时出错」；改用 Choreographer 等帧（只依赖主线程 Looper）。
        //      42 是 1.17.0：应用内在线升级（GitHub Releases / 自定义 update.json、下载校验、
        //      FileProvider 拉起系统安装器、安装未知应用引导与固定中文提示）；
        //      41 是 1.16.1：飞书列名带年级（高三 17 班 / 老列「17班」原地改名）+ 写记录改用列名
        //      （修 1254045 FieldNameNotFound）+ 状态图固定中文提示与 ViewTree owner 修复；
        //      40 是 1.16.0 学校预设（楼栋 / 楼层下拉 + SSID 前缀点选）；39 是 1.15.0 WiFi 对应表 +
        //      楼层分组 + 自动流程提示；38 是 1.14.0 自动测速归档 + 小结 + 导出覆盖；37 是 1.13.0
        //      年级推演 + 自动连 WiFi；36 是 1.12.0 年级管理；35 是 1.11.3 删「本周结论」卡
        // 45 = 1.19.0：① 归档截图改「根布局坐标 + 卡片起点向下量到结论底边」（CaptureGeometry 纯函数，
        //      有单测），不再混用 boundsInWindow / getLocationInWindow，修截图整体往下偏、上方卡片
        //      改动影响截图区域；② 网络连接：进没绑 SSID 的班先断开 App 自己的 specifier 连接并释放
        //      失败/取消/去系统列表前的请求（否则系统列表里点其他网络没反应），连接中可取消、可重试；
        //      ③ 界面统一：顶部胶囊按钮 + 版本号挪位、圆角描边收敛 AppStyle、弹窗排版、格子状态色 180ms 过渡。
        // 46 = 1.20.0：① 「串网」只认测速时落盘的 record.net.ssid（不再拿当前连着谁判），
        //      连别的网去准备测其他班时，已测班不再被误标橙；② 班号格式互转（编码 ⇄ 手写
        //      1班，转回时把当前推演年级钉成人工年级，不掉分组）+ 管理模式多选批量移入年级
        //      / 楼层分组；③ 学校预设楼栋下可设楼层 / 房间号并绑定 SSID 前缀，选楼栋→选楼层
        //      的层级选择器（详情手动设置 / 批量移入分组共用），预设改横排胶囊；
        //      ④ 网络测试卡显示「位置 / 楼栋 楼层」。
        // 47 = 1.21.0：① 底层存储修正 —— 清单不再写 JSON null 的 grade（Android org.json 的
        //      optString 会把 JSON null 读成字面量 "null"，1.20.x 上编码班全挤进「null」组：
        //      按规律设 WiFi / 转回手写班名重复都出在这）；读取统一判 null + 认旧 "null"、
        //      手写班缺人工年级按建校 id 前缀救回；② 按楼层/路线分组与按规律设 WiFi 的分组
        //      用上学校预设楼栋/路线（还没班的预设也列出来）；③ 年级管理每行可点删除并说明
        //      规则；④ 管理态滑动多选；⑤ 学校列表长按学校卡进入管理、点空白退出；
        //      ⑥ WiFi 对应表从文件导入 Excel(.xlsx)/CSV/TSV + 导出 CSV 备份。
        // 48 = 1.22.0：① 删除年级独立成单独页（只判顺序：只能从最后一个删、至少留一个），
        //      里面有班也能删 —— 那些班进入「未分组」并记原年级，之后新建同名年级自动归回
        //      （编码班继续按编码滚）；② 逐班编辑分组输入框旁 × 一键清掉分组（已保存的立即落盘）；
        //      ③ WiFi 对应表新增「批量填入楼层分组」独立页：选楼栋/楼层 → 网格点选/滑动选
        //      未分组的班 → 一次写入；④ 按规律设 WiFi 弹窗重排（去掉弹窗内 LazyColumn /
        //      横向滚动，只留一个纵向滚动 Column + FlowRow），闪退加固；⑤ 学校预设选中楼栋后
        //      可一键预设 5 层楼（1楼~5楼），仍可手动增删楼层/房间号。
        // 49 = 1.23.0：国内网络直连 GitHub 资产不稳 —— 升级下载 / 读清单的线路尝试顺序重排为
        //      「用户填的自定义镜像（填了才加）→ 内置镜像（ghfast.top / gh-proxy.com /
        //      gh-proxy.org）→ 直连（最后兜底）」；换线路提示按线路类型区分
        //      （镜像失败换下一条写「当前线路不通…」，退到直连写「镜像线路都不通，改走直连」）。
        // 50 = 1.24.0：① 「批量填入楼层分组」楼栋胶囊可长按拖动排序（落盘学校预设），
        //      没选楼栋时上下滑动只滚列表不划选班级，选了楼栋拖到网格顶/底自动滚动继续划选；
        //      ② 年级可删任意年级（不再只能删最后一个）：删中间/前面的年级时，排在它后面的
        //      编码班把当前年级钉成人工年级（不串年级也不变已毕业），删除页改成列表任选；
        //      ③ 「按规律设 WiFi」改全屏 Dialog + LazyColumn（同批量填入页）并对计算全包
        //      runCatching；另加全局崩溃记录 CrashLog（filesDir/last_crash.txt，下次启动可复制）；
        //      ④ WiFi 对应表逐班编辑的「楼层 / 分组」输入框旁加 ▾ 下拉，可从学校预设楼层点选，
        //      也可照旧手写。
        // 51 = 1.25.0：① 班级列表「按楼层 / 路线」分组顺序改为跟学校预设楼栋顺序同步（= 批量填入页拖出来的楼栋顺序；同栋内与手写路线仍自然排，未分组最后）；② 全屏弹窗（批量填入 / 按规律设 WiFi）改 decorFitsSystemWindows = false + 底部操作区单独 navigationBarsPadding，修底部确认按钮被导航栏压住只露蓝边；③ 批量填入选了楼栋后网格仍可上下滑动滚动（手势整块挂网格外层：点 = 选中，长按后拖过 = 连续划选 + 边缘自动滚），不再只能选当前显示的班；④ 批量填入点确认写入后不退出页面：清空已选、刷新未分组列表并提示，可继续分其他班。
        // 53 = 1.27.0：① 班级列表顶栏再调：第一行只留学校信息（校名 ▾ + 版本号），管理 / 导出 / 状态图
        //      三个小胶囊整排挪到日期胶囊同一行靠右；「小结」挪到飞书状态行最右边；
        //      ② WiFi 对应表逐班编辑：去掉右侧 ▾（和 × 易混），整个「楼层 / 分组」框点一下弹出层级选择；
        //      ③ 楼层和楼栋分开：弹窗先选楼栋 / 路线，再选这栋楼的楼层 / 房间号（不再把「楼栋 楼层」
        //      拍平成几十项挤在一个下拉里），底部仍留手写框。
        // 52 = 1.26.0：① 班级列表顶栏重排 —— 版本号挪回学校信息行（校名 ▾）右侧，管理 / 导出 / 状态图统一成同一套小号半透明胶囊（高 28dp / 11sp / 内边距 8dp、无描边），三个并排缩到一行；② 网络测试卡「位置 / …」不再另起一行，跟在 WLAN / SSID 后面同一行（中间留 10dp）；③ 归档截图起点从卡片外框顶边改成「网络测试」标题行顶部（SectionCard 支持 titleModifier 锚点），不再带上方留白 / 上一张卡片尾巴；④ 楼层录入位置加固：学校预设打开即默认选中第一栋楼并自动选中新加楼栋，楼层 / 房间号录入区立刻可见；逐班编辑第三列「楼层 / 分组」加宽、占位文案明确为楼层录入处。
        // 54 = 1.28.0：① 批量填入楼层分组里「楼层」不再是必选项 —— 选了有楼层的楼栋但不点楼层，直接按楼栋名填入（点楼层才细化成「楼栋 楼层」）；② 下方确认按钮加固 —— 新建 ModalInsets.kt （rememberModalSafeInsets：读 Dialog 的系统栏 inset，读到 0 时兜底上 28dp / 下 48dp），逐班编辑的「楼层 / 分组」选择弹窗 GroupPickDialog 从 AlertDialog 改成全屏 Dialog（内容单独滚动、底部「确定」固定 + imePadding 让开键盘），BatchGroupFillDialog / SsidRuleDialog 顶部与底部也改用自算安全边距。
        // 55 = 1.29.0：① 网络测试卡的位置信息去掉「位置 /」前缀，直接显示楼栋 / 楼层；② 截图归档统一走 captureCard()：滚动后等最新 captureFrame 连续两帧稳定再裁，修手动「截图归档」用滚动前旧坐标裁出半张图的问题。
        // 56 = 1.30.0：网络测试卡的位置 / 分组信息只到楼栋 —— 新增 FloorPicker.buildingOnly（按预设拆出楼栋，「1号楼 3楼」只显示「1号楼」；手写路线 / 纯楼层原样保留），RoomDetailScreen 传 buildingOnly(groupOf(room), presets) 给 NetTestCard。
        // 57 = 1.31.0：① 网络测试卡的位置回退为完整分组值（与网络连接卡「楼层分组」同一值，撤销 1.30.0 的 buildingOnly）；② 修「截图归档把归档前的结论印进图里」—— RoomVerdicts.of 新增 archivingShot 参数，截图期间结论按归档完成后的值算（已测未归档→正常、未测→已归档未测），串网/网络差/无信号不因此洗白。
        // 58 = 1.32.0：批量填入楼栋分组的网格改成「可批量设置的班」筛选 —— 没设置分组的班 + 只设了选中楼栋、还没设楼层的班（RoomGroups.batchCandidates 纯函数 + 2 用例），选楼层后即可给已设楼栋的班批量补「楼栋 楼层」；格子上亮出现有分组，楼栋没配楼层时给出引导提示。
        // 59 = 1.33.0：批量填入分组支持批量修正 —— 网格改列「属于选中楼栋的全部班」（含已设楼层的，RoomGroups.batchCandidates 加 showAll 参数），新增「显示全部班」开关（楼栋设错时看到所有班并改派到正确楼栋）；已是写入值的格子标绿且不进全选，按钮区分「填入 / 覆盖写入（N 个会改动原分组）」。
        // 60 = 1.34.0：班级卡片（主页网格的格子）显示已设置的楼栋 / 楼层 —— 班名下加一行
        //      9sp 小字，值为楼层分组的原值（含手写路线，TileLabeling.groupBadgeOf 纯函数
        //      + 2 用例）；没设置分组的班不渲染这一行，布局保持原两行。格子高 51 → 62dp。
        // 61 = 1.35.0：「按规律设 WiFi」支持全部楼层分组一次生成 —— 分组区新增「全部楼层分组」
        //      胶囊（设了分组的班跨楼栋一起套模板，模板空着按「前缀+楼层+序号」打底）；新增占位符
        //      {p} 楼栋绑定前缀 / {b} 楼栋名 / {f} 楼层名（按各班分组 FloorPicker.parse 拆取值，
        //      手写路线 / 没绑前缀 / 只设楼栋逐行报错不写入）；{idx}/{i} 改按楼层分组重开序号
        //      （单分组场景不变）。SsidTemplate 纯函数 + 5 用例。
        // 62 = 1.36.0：SSID 按预设自动推导（运行时跟随，手动优先）—— 楼栋绑定前缀 + 楼层数字 +
        //      楼层内序号（惟勤楼绑 WQin、4楼第4个班 → WQin-4-4），新增 SsidAuto 纯函数；
        //      InspectionUiState 加 autoSsidMap / effectiveSsidMap，ssidOf 改为手动 ?: 自动；
        //      逐班编辑每行标「自动 / 手动」（改过才锁手动，清空回自动，diffMeta 同口径）；
        //      导出 / 周小结 / 飞书 / 批量移入分组判空 / 按规律设 WiFi 对比原值全走生效表。
        versionCode = 62
        versionName = "1.36.0"
    }

    buildTypes {
        release {
            // 自己用，不混淆，方便以后看崩溃堆栈
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 用 debug 签名打包 release，方便直接安装到手机（不对外发布）
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    // LocalLifecycleOwner + LifecycleEventObserver：从系统设置返回时自动刷新 WiFi 状态
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")

    debugImplementation("androidx.compose.ui:ui-tooling")

    // 纯 JVM 单元测试：周算法、教学周、班序这些纯逻辑不该只能靠真机试
    testImplementation("junit:junit:4.13.2")
    /**
     * 真版 `org.json`，**只给单元测试用**。
     *
     * `android.jar` 里那份是空壳（每个方法都抛 "not mocked"），所以测试进程里
     * 解析不了 JSON —— 这也是为什么清单读写、manifest 读写一直没测。
     * 加这一行之后，`ClassRepository` 的「v1 老格式能不能读成 v2」这种
     * 一旦读错就会丢光班级清单的地方，终于能在本机跑用例验证。
     *
     * 只在 testImplementation，不进 APK。
     */
    testImplementation("org.json:json:20231013")
}

/**
 * 单元测试的公共配置。
 *
 * **测试的写法与边界见工程根目录的 `单元测试指南.md`** —— 一句话：只有不碰
 * `android.*` / `org.json` 的纯 Kotlin 逻辑才能在这里测（所以周算法、教学周、
 * 班序在，`TermCalendar` 的读写不在）。加功能时顺手给纯逻辑补用例，别等发版前补。
 *
 * `testLogging` 是为了让失败信息**直接在控制台看得见**：默认只打一行
 * `ComparisonFailure at XxxTest.kt:73`，还得去开 HTML 报告才知道哪条断言、
 * 期望值是什么。开了之后 `expected:<15> but was:<16>` 直接打印出来。
 */
tasks.withType<Test>().configureEach {
    testLogging {
        events("passed", "skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showStandardStreams = false
    }
    // 断言里常有中文，Windows 控制台默认 GBK —— 定成 UTF-8 免得乱码
    systemProperty("file.encoding", "UTF-8")
}

/**
 * 单元测试在**中文路径**下的绕行（本工程放在 `F://网络巡查//`）。
 *
 * 现象：`gradle test` 报 `ClassNotFoundException: ...WeekUtilTest` —— 类明明编译出来了
 * （`build/tmp/kotlin-classes/debugUnitTest` 里就是），测试进程就是看不见；
 * 把测试类单独复制到纯英文目录后，测试能跑起来，但接着报 `NoClassDefFoundError: WeekUtil`。
 * 也就是说 Gradle 传给 Test worker 的 classpath 上，**凡是带中文的条目全部失效**。
 * （同一个 JDK 手动 `java -cp "F://网络巡查//..."` 是正常的，问题出在传递方式上；
 *  AGP 那边也是靠 `android.overridePathCheck=true` 硬开的。）
 *
 * 处理：执行前把 classpath 里属于本工程的条目全部复制到纯 ASCII 的临时目录，
 * 用副本替换原条目。工程搬到纯英文路径后，这段只是多复制几 MB，不影响结果。
 *
 * **不要删这段**：删掉之后测试会在启动阶段就挂，报的错还完全看不出跟路径有关。
 */
tasks.withType<Test>().configureEach {
    val stageRoot = File(System.getProperty("java.io.tmpdir") ?: "C:/", "wifiinspect-unit-test")
    doFirst {
        stageRoot.deleteRecursively()
        stageRoot.mkdirs()
        val projectPrefix = rootProject.projectDir.absolutePath
        val staged = classpath.files.mapIndexedNotNull { index, file ->
            if (!file.exists()) return@mapIndexedNotNull null
            if (!file.absolutePath.startsWith(projectPrefix)) return@mapIndexedNotNull file
            val target = File(stageRoot, "cp$index")
            if (file.isDirectory) file.copyRecursively(target, overwrite = true) else file.copyTo(target, overwrite = true)
            target
        }
        classpath = files(staged)
    }
}
