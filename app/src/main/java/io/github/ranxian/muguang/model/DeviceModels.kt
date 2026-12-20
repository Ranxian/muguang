package io.github.ranxian.muguang.model

import com.google.gson.annotations.SerializedName

data class DeviceInfo(
    /** 官方 DTO 主键是 PascalCase（`DevID`），camelCase 只是别名；两边都接 */
    @SerializedName(value = "deviceId", alternate = ["DevID"])
    val deviceId: Int,
    @SerializedName(value = "deviceName", alternate = ["DevName"])
    val deviceName: String,
    val snCode: String,
    /** 官方主键是 `devMac`（别名 `macAddress`）——只认 camelCase 时老接口拿不到 MAC */
    @SerializedName(value = "macAddress", alternate = ["devMac"])
    val macAddress: String,
    /**
     * ⚠️ 官方 DTO 里这是 **String**（可能下发空串），这里保持 Double 但注册了
     * 宽松 TypeAdapter（见 `SafeApi`）：空串/非数字按 0 处理，不会让整条设备信息解析失败。
     */
    val withholdMoney: Double,
    @SerializedName(value = "onlineStatusId", alternate = ["isOnline"])
    val onlineStatusId: Int,
    // 服务器返回的设备大类（饮水机 = 5），用于精确识别；缺失时回退到名称判断
    @SerializedName(value = "bigTypeId", alternate = ["Dsbtypeid"])
    val bigTypeId: Int? = null,
    @SerializedName(value = "bigTypeName", alternate = ["DsbName"])
    val bigTypeName: String? = null,
    /**
     * 服务端的小类 id。`=1`（名称通常是「热水表」）那类是**只能靠手机蓝牙直连**
     * 控制的水表，本项目未实现该通道。见 [needsBluetoothControl]。
     */
    @SerializedName(value = "smallTypeId", alternate = ["DevTypeID"])
    val smallTypeId: Int? = null,
    @SerializedName(value = "smallTypeName", alternate = ["DevTypeName"])
    val smallTypeName: String? = null,
    /**
     * **服务端直接标记的蓝牙设备**——判断蓝牙表最可靠的字段。
     *
     * 比 [smallTypeId] 靠谱：那是我们自己从样本里归纳的规律（样本仅 2 校），
     * 而这个字段是服务端的明确标记。
     *
     * ⚠️ 可空：旧接口或某些学校可能不返回它。**取不到时不能当成 false**
     * （会漏判），所以 [needsBluetoothControl] 里是和 [smallTypeId] 取「或」。
     */
    val isBle: Boolean? = null,
    /** 通信类型 id（服务端字段 `communicationTypeId`），暂未使用，留作诊断 */
    val communicationTypeId: Int? = null,
    /** 真实 MAC。部分设备 `macAddress` 是虚拟的，优先用这个 */
    val realMac: String? = null,
    /**
     * 官方主键 `devTypeStatus`。部分老接口只发 `communicationTypeId`，
     * 海尔分支判据统一走 [isHaierDevice]（两者取第一个非空）。
     * ⚠️ 不能给本字段加 `communicationTypeId` 别名——下面已有同名字段，
     * Gson 会报 "declares multiple JSON fields"。
     */
    val devTypeStatus: Int? = null,
    val childTypeId: Int? = null,
    val bindDeviceSnCode: String? = null,
    /**
     * 设备所在的区域 / 楼栋 / 楼层（`device/info/mac` 与楼层设备列表都带）。
     * 用来定位「洗衣房」里这台设备在哪一层——绑定洗衣机的真实阶段
     * （洗涤中 / 漂洗中 / 脱水中 / 异常）来自那一层的设备清单。
     * 老绑定记录里没有这几项（null），用到的地方都要按「未知位置」兜底。
     */
    val areaId: Long? = null,
    val buildingId: Long? = null,
    val buildingName: String? = null,
    val floorId: Long? = null,
    val floorName: String? = null
) {
    /**
     * 是否属于「只能靠手机蓝牙直连控制」的水表。
     *
     * ## ⚠️ 这里踩过一个**严重**的坑，别退回老写法
     *
     * 最初写成 `isBle == true || smallTypeId == 1`，结果**把整个学校的 4G 表都误判了**：
     * `smallTypeId == 1` 的含义是「热水表」这个**通用类型名**，不是蓝牙特征——
     * 实测某校（projectId=905）的 162 条设备记录**全是 `smallTypeId == 1`**，
     * 而它们是能正常云端开阀的 4G 表。判错之后所有设备都走蓝牙通道、全部开阀失败。
     *
     * ## 现在只用 `isBle`
     *
     * ⚠️ 但要注意：**服务端目前并不下发这个字段**（实测某校的日志里 `isBle` 出现 0 次），
     * 所以这个判据在当前数据下**恒为 false**——也就是蓝牙表暂时识别不出来，
     * 会退回「走云端通道 → 服务端回 306」的原有表现。
     *
     * **这是刻意的保守取舍**：
     * - 漏判的代价 = 回到改之前的样子（提示「设备不在线」），用户只是少一个功能
     * - 误判的代价 = **全校设备都开不了**（已经真实发生过一次）
     *
     * 两者完全不对称，所以宁可漏判。
     *
     * ## 要让蓝牙表真正可识别，需要
     *
     * 找到服务端**确实会返回**的区分依据（比如某些学校的 `communicationTypeId`
     * 或设备名规则），并且**先在多个学校验证过再启用**。
     * 在那之前，蓝牙表的入口应当由用户手动指定，而不是靠猜。
     */
    val needsBluetoothControl: Boolean get() = isBle == true

    /** 海尔设备：官方 `isHaier` 分支按 `devTypeStatus == 7` 判断，老接口回落 `communicationTypeId` */
    val isHaierDevice: Boolean get() = (devTypeStatus ?: communicationTypeId) == 7

    val isWasher: Boolean get() =
        bigTypeId == 6 ||
            deviceName.contains("洗衣机") ||
            deviceName.contains("洗烘") ||
            isShoeWasher

    val isLaundry: Boolean get() = isWasher

    /**
     * 洗鞋机。官方 6.5.29 `DeviceOrderWashAdapter` 用 `childTypeId` 区分洗衣类设备：
     * **1 洗衣机 / 2 烘干机 / 3 洗鞋机**；实测某校洗鞋机为
     * `洗鞋--7栋-1层-1`、`childTypeId=3`、`smallTypeId=3`（「洗鞋」）、`bigTypeId=6`。
     *
     * 判据：小类名 / 设备名前缀直接指向洗鞋的，无条件认；`childTypeId == 3` 只在
     * 大类确属洗烘设备（`bigTypeId == 6`）时才算——别的设备大类里这个编号
     * 是什么意思没有样本，不能拿来当洗衣类设备的证据。
     */
    val isShoeWasher: Boolean get() =
        smallTypeName?.contains("洗鞋") == true ||
            deviceName.startsWith("洗鞋") ||
            (childTypeId == 3 && bigTypeId == 6)

    /** 烘干机（官方 `childTypeId=2`）。只做识别与标注，下单链路与洗衣机同一条 */
    val isDryer: Boolean get() =
        !isShoeWasher && (
            smallTypeName?.contains("烘干") == true ||
                deviceName.startsWith("烘干") ||
                deviceName.startsWith("干衣") ||
                (childTypeId == 2 && bigTypeId == 6)
            )

    /** 洗衣类设备的统称：洗衣机 / 洗鞋机 / 烘干机 */
    val laundryTypeName: String get() = when {
        isShoeWasher -> "洗鞋机"
        isDryer -> "烘干机"
        else -> "洗衣机"
    }

    /**
     * 是否是寝室里的**淋浴热水器**（`热水器-…` / `热水表-…` / `热水变-…`）。
     *
     * 「我的热水器」自动检测的判据。排除法和 [isDrinkingWater] 的正向判据原则一致：
     * 洗衣机、饮水机、洗手台各有自己的绑定/展示路径，不参与热水器检测；
     * 剩下的「无类型词可归」的水路设备（kind = OTHER）就是淋浴用的那台。
     *
     * ⚠️ 洗手台必须排除——它也叫「热水器」（`洗手台热水器`），
     * 但它管的是洗漱，和洗澡用的淋浴热水器是两个出水点，
     * 混进检测会让「我的热水器」随机绑到洗手台那台。
     */
    val isShowerHeater: Boolean get() =
        !isDrinkingWater && !isWasher && !deviceName.startsWith("洗手台")

    /**
     * 界面显示名。
     *
     * 普通洗衣机只留位置（`洗衣--7栋-1层-102` → `7栋 1层 102`，图标已经说明它是洗衣机）；
     * 洗鞋机 / 烘干机把类型写回名字——它们和同层的洗衣机是并列的几种设备，
     * 只显示 `7栋 1层 1` 的话，用户分不清那是一台洗衣机还是别的什么。
     */
    val displayName: String get() {
        val location = formatDeviceName(deviceName)
        return if (isShoeWasher || isDryer) "$laundryTypeName · $location" else location
    }
    val locationOnly: String get() = displayName

    /**
     * 是否直饮水机。
     *
     * ⚠️ **判据必须「正向」——只有明确指向饮水机的证据才算**，
     * 不能靠"排除掉已知的淋浴前缀，剩下的就是饮水机"。
     *
     * 这里踩过一个坑：原先最后一个条件是
     * `contains("热水") && !startsWith("热水器") && !startsWith("热水表")`，
     * 即**枚举两种淋浴前缀，把其余所有「热水X」都当饮水机**。
     *
     * 某林业大学的表叫「**热水变**--1栋宿舍-11层-1001」——
     * 既不以「热水器」也不以「热水表」开头，于是被这条规则捞成饮水机：
     * 界面显示绿色 ♨️「饮水机 · 热水」「正在接热水」，而它明明是淋浴用的热水表。
     *
     * 根本问题在于**淋浴设备的名字天然就含「热水」**（热水表 / 热水器 / 热水变 /
     * 热水机 / 热水源…），用「含热水且不是某某」来判饮水机，
     * 等于**每遇到一种新命名就要补一次白名单**——这是打地鼠，不是判据。
     * 所以这里改成：只要没有饮水机**独有**的特征词，就不算饮水机。
     */
    val isDrinkingWater: Boolean get() =
        // ① 服务端的大类字段是权威判据，优先信它
        bigTypeId == 5 || bigTypeName?.contains("饮") == true ||
            // ② 名称兜底：必须是饮水机独有的词。
            //    「饮水」「直饮」不会出现在淋浴设备上；
            //    「开水机 / 开水器」也是饮水机专用叫法。
            deviceName.contains("饮水") || deviceName.contains("直饮") ||
            deviceName.contains("开水机") || deviceName.contains("开水器") ||
            // ③ 「冷水」保留：淋浴设备不会叫这个名字
            //    （「直饮冷水」已被 ② 的「直饮」覆盖，这里是给只叫「冷水-xxx」的学校兜底）
            deviceName.contains("冷水")

    /** 饮水机是否出热水（否则为冷水） */
    val isHotWater: Boolean get() =
        deviceName.contains("热") || deviceName.contains("开水") || bigTypeName?.contains("热") == true

    /** 设备类型名称 */
    val typeName: String get() = when {
        isDrinkingWater -> "饮水机"
        isWasher -> laundryTypeName
        deviceName.startsWith("洗手台") -> "洗手台"
        else -> "热水器"
    }

    val typeEmoji: String get() = when {
        isDrinkingWater -> if (isHotWater) "♨️" else "❄️"
        isShoeWasher -> "👟"
        isWasher -> "🧺"
        deviceName.startsWith("洗手台") -> "🪥"
        else -> "🚿"
    }

    /**
     * 设备类型说明，给小组件副标题这类"小字"位置用。
     * 措辞与账单里的 [io.github.ranxian.muguang.model.BillDTO.deviceTypeLabel] 保持一致。
     */
    val typeLabel: String get() = when {
        isDrinkingWater -> if (isHotWater) "直饮水机 · 热水" else "直饮水机 · 冷水"
        isWasher -> laundryTypeName
        deviceName.startsWith("洗手台") -> "洗手台热水器"
        else -> "卫生间热水器"
    }

    /**
     * 设备类型的语义分类。
     *
     * 原来这里直接返回写死的 Color，等于把「皮肤」钉在模型层里：
     * 换风格时同一台设备的色块不会跟着变，只能到处补 if。
     * 模型只描述「是什么设备」，具体颜色交给 UI 层按当前风格派生（见 deviceTint）。
     */
    val deviceKind: DeviceKind get() = when {
        isDrinkingWater -> DeviceKind.DRINKING
        isWasher -> DeviceKind.WASHER
        deviceName.startsWith("洗手台") -> DeviceKind.SINK
        else -> DeviceKind.OTHER
    }

    val statusText: String get() = when {
        isDrinkingWater -> if (isHotWater) "正在接热水" else "正在接凉水"
        isShoeWasher -> "正在洗鞋"
        isDryer -> "正在烘干"
        isWasher -> "正在洗衣"
        deviceName.startsWith("洗手台") -> "正在洗漱中"
        else -> "正在沐浴中"
    }

    companion object {
        fun formatDeviceName(name: String): String {
            val formatted = name
                // 1. 必须先处理「热水器 / 热水表 / 热水变」——否则下面按"热水"开头的规则
                //    会先吃掉"热水"，导致「热水表-xxx」被处理成「表 xxx」。
                //    「热水变」是某林业大学的命名（`热水变--1栋宿舍-11层-1001`），
                //    漏了它的话显示名会残留「热水变  1栋宿舍 1001」。
                //    ⚠️ 若将来又出现新的「热水X」命名，在这里补的同时**务必确认
                //    [isDrinkingWater] 不会把它误判成饮水机**——那边是正向判据，已经不会了。
                .replace(Regex("^热水[器表变][- ]*"), "")
                // 2. 饮水机前缀（直饮冷水 / 直饮热水 等）
                .replace(Regex("^直饮[- ]*(开水|冷水|热水|温水)[- ]*"), "")
                .replace(Regex("^(开水|冷水|温水)[- ]*"), "")
                .replace(Regex("^(平衡|直饮水?机?)[- ]*"), "")
                // 3. 洗手台前缀
                .replace(Regex("^洗手台\\d*[- ]*"), "")
                // 4. 洗衣类前缀（见 [LAUNDRY_PREFIX]：`洗衣机-` 与 `洗衣--` 两种命名都认）
                .replace(LAUNDRY_PREFIX, "")
                .replace(Regex("[- ](直饮)?(开水|冷水|热水|温水)$"), "")
                .replace(Regex("-\\d+层-"), "-")
                .replace(Regex("洗手台$"), "房")
                .replace("-", " ")
                .trim()
            return formatted.ifEmpty { name }
        }

        /**
         * 设备类型词，`roomKey` / `inSameRoom` 剥前缀用的那一份。
         * ⚠️ 改这里要同步看 [LAUNDRY_PREFIX] 的说明。
         */
        private const val TYPE_WORDS =
            "热水[器表变]|洗手台\\d*|洗衣机|洗烘机|洗鞋机|烘干机|干衣机|" +
                "直饮(?:开水|冷水|热水|温水)|开水机?|冷水|温水|平衡|直饮水?机?"

        /**
         * 洗衣类设备的类型前缀，[formatDeviceName] 第 4 步用。两种命名都要认：
         *
         * - `洗衣机-3F-02` / `洗烘机-…`：带「机」字，分隔符可有可无（老写法保持不变）；
         * - `洗衣--7栋-1层-102` / `洗鞋--7栋-1层-1`：**没有「机」字、双横线**。
         *   实测某校（吉安幼专）全部洗衣类设备都是这种命名——只认「洗衣机」的话前缀
         *   剥不掉，首页会显示「洗衣  7栋 1层 102」，寝室筛选的键也只能靠尾部匹配蒙对。
         *
         * ⚠️ 裸类型词（`洗衣` / `洗鞋` …）后面必须**至少一个分隔符**才算前缀：
         * 「洗衣房-3号机」这类公共洗衣房设备名里的「洗衣」不是类型前缀，
         * 剥了会改变它的寝室键，原本被寝室筛选挡在外面的机器会全部冒出来。
         */
        private val LAUNDRY_PREFIX = Regex(
            "^(?:洗衣机|洗烘机|洗鞋机|烘干机|干衣机)[- ]*|(?:洗衣|洗烘|洗鞋|烘干|干衣)[-]+"
        )

        /**
         * 开头的设备类型：`热水表-` / `热水变--` / `洗手台54-` / `直饮冷水-` / `洗衣--` …
         *
         * ⚠️ 这个正则必须和 [formatDeviceName] 的第 1 条保持一致。
         * 少剥一种前缀，那台设备的 [roomKey] 就会和同寝室另一台设备对不上，
         * 表现为**绑定寝室后那台设备被筛掉、列表里看不到**。
         */
        private val ROOM_PREFIX = Regex(
            "^(?:(?:$TYPE_WORDS)[- ]*|(?:洗衣|洗烘|洗鞋|烘干|干衣)[-]+)"
        )

        /** 结尾的设备类型：`…-320洗手台` / `…-320热水表` */
        private val ROOM_SUFFIX = Regex(
            "[- ]*(?:热水器|热水表|洗手台|卫生间|洗漱台|浴室|淋浴间|淋浴" +
                "|饮水机|直饮水|开水机|开水器|水龙头|水房|洗衣机|洗烘机|洗鞋机|烘干机)$"
        )

        /**
         * 「寝室关键词」——判断两台设备在不在同一间寝室，就比这个。
         *
         * ## 规则
         *
         * 把设备名**掐头去尾**：剥掉开头的设备类型前缀、结尾的设备类型后缀、
         * 结尾的「房」字，剩下的就是寝室标识。取不到返回 null。
         *
         * | 设备名 | 关键词 |
         * |---|---|
         * | `热水表-龙川北苑-3号楼南-3层-320房` | `龙川北苑-3号楼南-3层-320` |
         * | `洗手台54-龙川北苑-3号楼南-3层-320洗手台` | `龙川北苑-3号楼南-3层-320` |
         * | `热水表-某校-1号楼-5层-829` | `某校-1号楼-5层-829` |
         *
         * ## 为什么不是「取最后一段」
         *
         * 取最后一段（`320`）看起来更简单，但那是**在只扫到一台设备时才出问题的规则**：
         * 列表里显示哪一条、存进去什么，取决于这次恰好扫到了热水表还是洗手台。
         * 同一间寝室会有两种结果——也就是「不会统一、保存的也不对」。
         * 掐头去尾得到的键**和设备无关**，扫到哪台都是同一个值。
         *
         * 顺带：键里带着楼栋和楼层，所以 `3号楼南-3层-320` 和 `3号楼北-3层-320`
         * 不会撞在一起。取最后一段就会撞。
         *
         * ## 三条不能动的规矩
         *
         * 1. **从原始设备名取，不从 [formatDeviceName] 的结果取。**
         *    [formatDeviceName] 是给界面看的，里面有 `.replace(Regex("洗手台$"), "房")`
         *    这种**凭空造字**的处理——拿它的结果当筛选依据，那个「房」在真实设备名里
         *    根本不存在，匹配必然落空。这正是外校那位报的「选择附近显示 829房、
         *    过滤结果为空」的根因。
         *
         * 2. **什么都不补、什么都不改。** 以前这里会「剥完只剩数字就补个房字」，
         *    就是上面那个 bug 的来源。
         *
         * 3. **这个函数必须是幂等的**：键过一遍还等于自己。绑定值存的就是键，
         *    筛选时会拿它再走一次 [inSameRoom]——不幂等就会自己筛掉自己。
         */
        fun roomKey(name: String): String? {
            var s = ROOM_PREFIX.replace(name, "")
            s = ROOM_SUFFIX.replace(s, "")
            s = Regex("[- ]*\\d+号机$").replace(s, "")
            s = s.removeSuffix("房")
            s = s.trim(' ', '　', '-', '_').lowercase()
            s = Regex("[-_\\s　]+").replace(s, "-")
            return s.ifEmpty { null }
        }

        /**
         * 寝室筛选的**唯一判据**：这台设备在不在 [boundKey] 代表的那间寝室里。
         *
         * ⚠️ 首页、小组件附近页、小组件主按钮——所有筛选都必须走这一个函数。
         * 以前首页筛原始设备名、小组件快照存的是格式化后的显示名，两份名字对不上，
         * 于是 App 里筛得干净、桌面上却还冒出别的寝室的设备。规则只能有一处。
         *
         * 两个条件：
         * - **相等**：绑定值就是选择附近存下来的完整键，正常情况走这条
         * - **以 `-键` 结尾**：兼容老版本存下来的短值（`320房` / `320`）。
         *   加那个 `-` 是为了不误伤——`…-1320` 不以 `-320` 结尾，`contains` 就会误匹配。
         *   用户已经绑过的值不能因为换算法就失效，否则升级后设备列表会突然全空。
         *
         * 取不出关键词（名字里只有类型词之类）时**放行**：宁可多显示几台，
         * 也不要因为一个怪名字把用户的设备全藏了。
         */
        fun inSameRoom(boundKey: String, deviceName: String): Boolean {
            val bound = boundKey.trim()
            if (bound.isEmpty()) return true
            val key = roomKey(bound) ?: return true
            val device = roomKey(deviceName) ?: return true
            return device == key || device.endsWith("-$key")
        }
    }
}

data class NearbyDevice(
    val name: String,
    val mac: String,
    val rssi: Int,
    val deviceInfo: DeviceInfo? = null
) {
    val displayName: String get() = deviceInfo?.displayName ?: DeviceInfo.formatDeviceName(name)
    val signalText: String get() = "信号强度: $rssi dBm"

    // 优先从 deviceInfo 获取类型，扫描阶段默认 🚿
    val typeEmoji: String get() = deviceInfo?.typeEmoji ?: "🚿"
    val deviceKind: DeviceKind get() = deviceInfo?.deviceKind
        ?: if (name.startsWith("洗手台")) DeviceKind.SINK else DeviceKind.OTHER
}

/** 设备类型的语义分类，颜色由 UI 层按当前风格派生。 */
enum class DeviceKind { DRINKING, WASHER, SINK, OTHER }
