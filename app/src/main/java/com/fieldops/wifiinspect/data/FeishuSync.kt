package com.fieldops.wifiinspect.data

/**
 * 把本地队列里的「脏周」写进飞书。**编排层，不做任何解析**。
 *
 * 一次 flush 的顺序是固定的，每一步都为下一步准备条件：
 * 1. 拿凭证 / 绑定，缺就直接返回（不联网）
 * 2. 换 token（本地缓存，2 小时内复用）
 * 3. 拉一次列清单 → 补缺的列 → 得到「列名 → field_id」
 * 4. 对每个脏周：算整行 → 找 record_id（缓存优先，没有就 search）→ update 或 create
 * 5. 写成功才删队列里那一周
 *
 * **写成功才删**这条很重要：先删后写的话，写失败那次的数据就永久丢了 ——
 * 而用户看到的是"同步成功了"（因为队列空了）。
 *
 * 为什么整行覆盖而不是按格写：一格变了，同一行那四个统计数也得跟着变，
 * 而格子是文本、飞书算不出来。代价是多人同时改同一周会互相覆盖（当前单人用）。
 */
class FeishuSync(
    private val schoolId: String,
    private val config: FeishuConfig,
    private val client: FeishuClient,
    private val queue: FeishuQueue,
    private val index: FeishuRowIndex,
    /**
     * 给一个教学周号，返回那一行要用的全部输入。返回 null 表示"这一周算不出来"
     * （教学周没设置、或者读盘失败）。
     *
     * 做成回调而不是直接依赖 `InspectionStore`：这个类因此完全不碰磁盘布局，
     * 换学期、换目录都不用改它。
     */
    private val source: (Int) -> FeishuWeekInput?
) {

    data class Report(
        val synced: List<Int> = emptyList(),
        val failed: List<Int> = emptyList(),
        val pending: Int = 0,
        /** 第一条错误的原因，直接弹给用户看。 */
        val error: String? = null,
        /** 补建了哪些列，用来在设置页说一句"已自动补 2 列"。 */
        val createdColumns: List<String> = emptyList(),
        /**
         * 因为「教学周设置变过」而丢弃的周。
         *
         * 丢弃不是失败：那一周的数据属于**另一个学期的第 N 周**，写进去就是错的。
         * 单列出来是为了能告诉用户"丢了什么、为什么" —— 静默丢数据比报错更糟。
         */
        val dropped: List<Int> = emptyList()
    ) {
        val ok: Boolean get() = error == null && failed.isEmpty()
    }

    data class Connection(
        val ok: Boolean,
        val message: String,
        val missingColumns: List<String> = emptyList()
    )

    // ---------------------------------------------------------------- 测试连接

    /**
     * 「测试连接」：只读，不改表。
     *
     * 除了证明凭证能用，还要把**缺哪几列**列出来 —— 用户在飞书里对着改比
     * 等同步报错再猜快得多。真正的补列发生在 flush 里，那一步是写的，不能在这个按钮后面。
     */
    fun test(onStage: ((String) -> Unit)? = null): Connection {
        val credentials = config.credentials()
            ?: return Connection(false, "还没填飞书应用的 App ID / App Secret")
        val binding = config.bindingOf(schoolId)
            ?: return Connection(false, "还没绑定多维表格，先把表格链接粘进来")

        return try {
            onStage?.invoke("正在获取访问凭证…")
            val token = tokenOf(credentials)
            onStage?.invoke("正在读取表结构…")
            val fields = withRetry() { client.listFields(token, binding.target) }
            val names = fields.map { it.name }.toMutableSet()
            val missing = FeishuSheet.FIXED_COLUMNS.filter { it.name !in names }
            val message = if (missing.isEmpty()) {
                "连接正常：表里共 ${fields.size} 列，固定列齐全"
            } else {
                "连接正常：表里共 ${fields.size} 列，缺 ${missing.size} 列（同步时会自动补）"
            }
            Connection(true, message, missing.map { it.name })
        } catch (e: FeishuException) {
            Connection(false, e.message)
        }
    }

    // ---------------------------------------------------------------- 知识库链接

    /**
     * 把知识库（wiki）链接解析成可用的表。
     *
     * 知识库里的多维表格，URL 里是 `/wiki/<节点 token>?table=tbl…` —— 节点 token
     * **不是** app_token，直接拿去调 Bitable 接口会报 `app_token is invalid`。
     * 先用 [FeishuClient.getWikiNode] 换出真正的 app_token，再拼上链接里的 table_id。
     *
     * 换这一下要联网（token 可能缓存着），所以放在「保存并测试」那一步，不做纯字符串解析。
     * 最常见的两种失败（没开知识库权限 / 应用不是知识库成员）修法完全不同，
     * 所以错误码在这里单独翻，不能套 Bitable 那句"把应用加成协作者"。
     */
    @Synchronized
    fun resolveWikiTarget(nodeToken: String, tableId: String): FeishuTarget {
        val credentials = config.credentials()
            ?: throw FeishuException(
                FeishuException.Kind.AUTH,
                null,
                "还没填飞书应用的 App ID / App Secret"
            )
        val token = tokenOf(credentials)
        val node = try {
            withRetry() { client.getWikiNode(token, nodeToken) }
        } catch (e: FeishuException) {
            throw explainWiki(e)
        }
        if (node.objType != "bitable") {
            throw FeishuException(
                FeishuException.Kind.UNKNOWN,
                null,
                "这个知识库节点不是多维表格（是 ${node.objType.ifEmpty { "未知类型" }}）。请粘那张多维表格的链接"
            )
        }
        if (node.objToken.isEmpty()) {
            throw FeishuException(
                FeishuException.Kind.UNKNOWN,
                null,
                "飞书没返回这张表的标识，确认这个知识库节点是多维表格后再试"
            )
        }
        return FeishuTarget(node.objToken, tableId)
    }

    /** 知识库接口的错误码翻人话。和 Bitable 那套不同：这里要的是知识库权限，不是表协作者。 */
    private fun explainWiki(e: FeishuException): FeishuException {
        val code = e.code ?: return e
        val message = when (code) {
            // 应用没开这个 API 权限（token 有、scope 没有）
            99991672 -> "应用还没开通知识库权限：开放平台 → 权限管理 → 搜「查看知识空间节点信息」开通，" +
                "再「创建版本 → 申请发布」"
            // 开了权限，但应用读不到这个知识库 / 这个节点
            131006 -> "应用读不到这个知识库节点：把应用加进这个知识库的成员（知识库设置 → 成员 → 添加应用），" +
                "或把应用加成本表的可编辑协作者"
            131005 -> "知识库里找不到这个节点：确认链接是那张多维表格的、表没被删，再复制一次链接"
            else -> return e
        }
        return FeishuException(e.kind, code, message)
    }

    // ---------------------------------------------------------------- 同步

    /** 把队列里的脏周全写一遍。调用方负责放到 IO 线程上。 */
    @Synchronized
    fun flush(onStage: ((String) -> Unit)? = null): Report {
        // 先取周号再查配置：中途放弃时才知道"是哪几周没写成功"。
        // 反过来的话报告里 failed 是空的、error 却有内容，两个字段自相矛盾
        val weeks = queue.pendingWeeks()
        if (weeks.isEmpty()) {
            return Report(pending = 0)
        }

        val credentials = config.credentials()
            ?: return fail("还没填飞书应用的 App ID / App Secret", weeks)
        val binding = config.bindingOf(schoolId)
            ?: return fail("还没绑定多维表格，先把表格链接粘进来", weeks)

        val token = try {
            onStage?.invoke("正在获取访问凭证…")
            tokenOf(credentials)
        } catch (e: FeishuException) {
            return fail(e.message ?: "获取访问凭证失败", weeks)
        }

        val synced = ArrayList<Int>(weeks.size)
        val failed = ArrayList<Int>()
        val dropped = ArrayList<Int>()
        var firstError: String? = null
        var columns: Columns? = null
        val created = ArrayList<String>()

        for (week in weeks) {
            val input = source(week)
            if (input == null) {
                failed += week
                if (firstError == null) firstError = "读不到第 $week 周的数据（教学周设置或数据目录可能变了）"
                continue
            }
            // 入队时的周一和现在算出来的不一致，说明中途改过教学周锚点（或者换了学期）。
            // 同一个「第 15 周」已经指向另一周了，照写就是往错行写数据
            val recordedMonday = queue.itemsOf(week)
                .lastOrNull { it.mondayKey.isNotEmpty() }?.mondayKey
            if (recordedMonday != null && recordedMonday != input.monday.toString()) {
                // 只从队列里剔掉，**不动任何数据**：这一周的房间记录还在本地，
                // 老师核对教学周后重新归档一次就能补上。写进表现在反而是错的 ——
                // 那一行的日期范围会和实际采集的那天对不上
                queue.removeWeek(week)
                dropped += week
                continue
            }
            try {
                if (columns == null) {
                    columns = ensureColumns(token, binding.target, input, onStage)
                    created += columns?.created.orEmpty()
                }
                val cols = columns ?: continue
                writeWeek(token, binding.target, input, cols, onStage)
                // 写成功才删队列：先删后写的话，失败那次的改动就永久消失了
                queue.removeWeek(week)
                synced += week
            } catch (e: FeishuException) {
                failed += week
                if (firstError == null) firstError = e.message
                // 列被删了重建会让 field_id 全部作废，缓存必须整份丢掉，
                // 否则后面几周会挨个再错一遍
                if (e.kind == FeishuException.Kind.STRUCTURE) columns = null
            }
        }

        if (synced.isNotEmpty()) config.saveLastSyncAt(System.currentTimeMillis())
        // 丢弃不是失败，所以只在**同时还有真失败**时顺带提一句，
        // 免得报表里写「权限不足」，用户完全看不到还有两周期被跳过
        val dropNote = if (dropped.isEmpty()) {
            null
        } else {
            "第 ${dropped.sorted().joinToString("、")} 周因为教学周设置变过被跳过（没写进表）"
        }
        return Report(
            synced = synced,
            failed = failed,
            pending = queue.pendingCount(),
            error = if (failed.isEmpty()) null else listOfNotNull(firstError, dropNote).joinToString("；"),
            createdColumns = created,
            dropped = dropped
        )
    }

    /**
     * 预建整学期的周行。
     *
     * 已经存在的那几行**只补身份列**，不动格子 —— 万一用户上周已经同步过第 3 周，
     * 重跑初始化不能把 48 个格子清空。
     */
    @Synchronized
    fun initWeeks(
        count: Int = DEFAULT_WEEKS,
        onStage: ((String) -> Unit)? = null
    ): Report {
        val credentials = config.credentials()
            ?: return fail("还没填飞书应用的 App ID / App Secret")
        val binding = config.bindingOf(schoolId)
            ?: return fail("还没绑定多维表格，先把表格链接粘进来")

        val inputs = (1..count).mapNotNull { source(it) }
        if (inputs.isEmpty()) {
            return fail("算不出教学周的日期，先在主页设置开学日期（第 1 周从哪天开始）")
        }

        val token = try {
            onStage?.invoke("正在获取访问凭证…")
            tokenOf(credentials)
        } catch (e: FeishuException) {
            return fail(e.message ?: "获取访问凭证失败")
        }

        val created = ArrayList<Int>()
        val failed = ArrayList<Int>()
        var firstError: String? = null
        var columns: Columns? = null
        val newColumns = ArrayList<String>()

        for (input in inputs) {
            try {
                if (columns == null) {
                    columns = ensureColumns(token, binding.target, input, onStage)
                    newColumns += columns?.created.orEmpty()
                }
                val cols = columns ?: continue
                val row = FeishuSheet.initRow(input.weekNo, input.monday, input.classes.size)
                val existing = index.get(input.weekNo)
                    ?: withRetry() {
                        client.findRecordId(token, binding.target, FeishuSheet.COL_WEEK, row.title)
                    }
                if (existing != null) {
                    index.put(input.weekNo, existing)
                    continue
                }
                onStage?.invoke("正在建第 ${input.weekNo} 周…")
                val id = withRetry() {
                    client.createRecord(token, binding.target, rowValues(row.initFields(), cols, row.title))
                }
                if (id.isNotEmpty()) {
                    index.put(input.weekNo, id)
                    created += input.weekNo
                }
            } catch (e: FeishuException) {
                failed += input.weekNo
                if (firstError == null) firstError = e.message
                if (e.kind == FeishuException.Kind.STRUCTURE) columns = null
            }
        }

        return Report(
            synced = created,
            failed = failed,
            pending = queue.pendingCount(),
            error = if (failed.isEmpty()) null else firstError,
            createdColumns = newColumns
        )
    }

    // ---------------------------------------------------------------- 内部

    /** [weeks] 是这次没能写成功的周。同步失败时"哪几周没写"必须记下来，否则报告自相矛盾。 */
    private fun fail(message: String, weeks: List<Int> = emptyList()): Report =
        Report(failed = weeks, pending = queue.pendingCount(), error = message)

    /** 本地 token 够用就不联网；不够就换一个并落盘。 */
    private fun tokenOf(credentials: FeishuCredentials): String {
        config.token()?.let { return it.value }
        val fresh = withRetry() { client.fetchToken(credentials) }
        config.saveToken(fresh.value, fresh.expireAtMs)
        return fresh.value
    }

    /**
     * 拉一次列清单，把缺的列补上，返回这次可写的列名集合。
     *
     * 写记录用**列名**：飞书的 `batch_create` / `batch_update` 的 `fields` 只认列名，
     * 塞 `field_id` 会报 `1254045 FieldNameNotFound`（field_id 只给字段结构接口用）。
     * 用户改列名时按新名字找不到旧列，会补建一列新的 —— 不会写失败。
     */
    private fun ensureColumns(
        token: String,
        target: FeishuTarget,
        input: FeishuWeekInput,
        onStage: ((String) -> Unit)?
    ): Columns {
        val existing = withRetry() { client.listFields(token, target) }
        val byName = LinkedHashMap<String, String>()
        val byNameType = HashMap<String, Int>()
        // 主键列可能叫「文本」（飞书新建表时的默认第一列），也可能就是我们的「教学周」。
        // 不是「教学周」的话，写行的时候要往它里面写周号，否则主键是空的：
        // 第一行或许能建，第二行就撞"主键重复"
        var primaryName: String? = null
        existing.forEach {
            byName[it.name] = it.id
            byNameType[it.name] = it.type
            if (it.primary) primaryName = it.name
        }

        // 类型被改过（比如把「完成数」改成了单选）比缺列更难查：
        // 写进去会报一串数字，用户完全看不出是"这一列的类型变了"
        val typeIssues = FeishuSheet.FIXED_COLUMNS.mapNotNull { column ->
            val actual = byNameType[column.name] ?: return@mapNotNull null
            if (actual == column.type.code) null else "${column.name}（应为${column.type.label}）"
        }
        if (typeIssues.isNotEmpty()) {
            throw FeishuException(
                FeishuException.Kind.STRUCTURE,
                null,
                "这几列的类型被改过：${typeIssues.joinToString("、")}。" +
                    "请在飞书里改回原类型，或删掉这几列让 App 重建"
            )
        }

        val classNames = FeishuSheet.columnNames(input.classes)
        val wanted = FeishuSheet.FIXED_COLUMNS +
            classNames.values.map { FeishuColumn(it, FeishuFieldType.TEXT) }
        val wantedNames = wanted.map { it.name }.toSet()

        // 1.16.0 及以前把唯一的手写班名直接当列名（高三 17 班 → 17班），表里可能已经
        // 建过这样一列。新规则下列名带年级，原地改名复用 —— 别留下「17班」+「高三 17 班」
        // 两列，也别丢那一列里已有的值。改名失败就照常补建新列，不能挡住同步本身。
        input.classes.forEach { room ->
            val newName = classNames[room.id] ?: return@forEach
            if (newName in byName) return@forEach
            val legacy = room.label.trim()
            if (legacy.isEmpty() || legacy == newName || legacy in wantedNames) return@forEach
            val legacyId = byName[legacy] ?: return@forEach
            if (byNameType[legacy] != FeishuFieldType.TEXT.code) return@forEach
            val renamed = runCatching {
                withRetry() {
                    client.renameField(token, target, legacyId, newName, FeishuFieldType.TEXT)
                }
            }.isSuccess
            if (renamed) {
                byName.remove(legacy)
                byNameType.remove(legacy)
                byName[newName] = legacyId
                byNameType[newName] = FeishuFieldType.TEXT.code
            }
        }

        val missing = wanted.filter { it.name !in byName }
        val created = ArrayList<String>(missing.size)
        if (missing.isNotEmpty()) {
            onStage?.invoke("正在补 ${missing.size} 列…")
            missing.forEach { column ->
                val field = withRetry() {
                    client.createField(token, target, column)
                }
                byName[column.name] = field.id
                created += column.name
            }
        }
        return Columns(byName.keys.toSet(), primaryName, created)
    }

    /**
     * 列名集合 + 主键列名。
     *
     * [primaryName] 单独拎出来是因为它可能不在 [names] 里（列名不是「教学周」，
     * 比如飞书新建表默认的「文本」），而每一次写行都必须给它一个非空且唯一的值。
     */
    private data class Columns(
        val names: Set<String>,
        val primaryName: String?,
        val created: List<String>
    )

    /**
     * 写一周。
     *
     * 缓存里的 record_id 可能是**上一张表**的（用户换过表），或者那一行被人手工删了。
     * 这时 update 会失败 —— 不重试的话用户得手动清缓存才能恢复。所以任何一次
     * 带缓存 id 的写入失败，都作废这条缓存、重新搜一遍再写一次。
     */
    private fun writeWeek(
        token: String,
        target: FeishuTarget,
        input: FeishuWeekInput,
        columns: Columns,
        onStage: ((String) -> Unit)?
    ) {
        val row = FeishuSheet.buildRow(input)
        val values = rowValues(row.fields(), columns, row.title)

        val cached = index.get(input.weekNo)
        if (cached != null) {
            try {
                withRetry() {
                    client.updateRecord(token, target, cached, values)
                }
                config.saveLastSyncAt(System.currentTimeMillis())
                return
            } catch (e: FeishuException) {
                index.remove(input.weekNo)
                if (e.kind == FeishuException.Kind.STRUCTURE ||
                    e.kind == FeishuException.Kind.PERMISSION
                ) {
                    // 权限问题重搜一遍也一样，别浪费一次搜索
                    throw e
                }
            }
        }

        onStage?.invoke("正在查找第 ${input.weekNo} 周…")
        val found = withRetry() {
            client.findRecordId(token, target, FeishuSheet.COL_WEEK, row.title)
        }
        if (found != null) {
            withRetry() {
                client.updateRecord(token, target, found, values)
            }
            index.put(input.weekNo, found)
        } else {
            val id = withRetry() {
                client.createRecord(token, target, values)
            }
            if (id.isNotEmpty()) index.put(input.weekNo, id)
        }
        config.saveLastSyncAt(System.currentTimeMillis())
    }

    /**
     * 列名 → 值。**key 保持列名**，不换成 field_id：飞书写记录只认列名，
     * 传 `fld…` 会报 `1254045 FieldNameNotFound`。表里不存在的列直接跳过，
     * 别拿一个不存在的字段名让整行失败。
     *
     * 末尾那段是**主键兜底**：如果表的主键不是「教学周」（飞书建表时默认叫「文本」），
     * 就把周号写进主键。不写的话主键为空 —— 第一行侥幸能建，第二行开始就失败，
     * 而且报错和"周号重复"长得一模一样，极难查。
     */
    private fun rowValues(
        fields: Map<String, Any?>,
        columns: Columns,
        weekTitle: String
    ): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>(fields.size + 1)
        fields.forEach { (name, value) ->
            if (name in columns.names) out[name] = value
        }
        val primary = columns.primaryName
        if (primary != null && primary !in out) out[primary] = weekTitle
        return out
    }

    /**
     * 退避重试。只重试 [FeishuException.retryable] 的那几类 ——
     * 权限错误重试十次还是权限错误，只是让用户多等 7 秒。
     *
     * 这里直接 `Thread.sleep`：调用方本来就在 IO 线程上，一次退避最多 4 秒，
     * 把整段编排拆成"状态机 + 定时器"换来的只是把顺序藏进回调里。
     */
    private fun <T> withRetry(block: () -> T): T {
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (e: FeishuException) {
                if (!e.retryable || attempt >= BACKOFF_MS.size) throw e
                val wait = BACKOFF_MS[attempt]
                attempt++
                runCatching { Thread.sleep(wait) }
            }
        }
    }

    companion object {
        /** 一学期按 20 周预建。多出来的周删起来比逐周补行便宜。 */
        const val DEFAULT_WEEKS = 20

        private val BACKOFF_MS = longArrayOf(1_000L, 2_000L, 4_000L)
    }
}
