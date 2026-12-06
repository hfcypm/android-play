package com.playhm.android.feature.lab

/**
 * 实验室列表的「拖拽顺序」纯 Kotlin 引擎（无 Android 依赖，可纯 JVM 单测）。
 *
 * 持久化格式是 `LabTool` 的枚举名列表（例如 `TODO,CALCULATOR,...`），
 * 它可能因为以下原因与当前枚举不完全一致，因此所有读取路径都必须经过 [normalize]：
 *
 * 1. **新增工具**：旧顺序里没有它 → 追加到末尾，不打断用户已排好的部分；
 * 2. **下线 / 改名工具**：旧顺序里有它、当前枚举没有 → 直接丢弃；
 * 3. **脏数据**（重复项、空串）→ 去重并过滤。
 */
object LabToolOrdering {

    /**
     * 把持久化的枚举名顺序应用到当前工具列表上。
     *
     * @param stored 持久化的顺序（枚举名，可能不完整 / 含脏数据）
     * @param all 当前可用的全部工具（默认声明顺序）
     * @return 与 [all] **元素集合完全相等**、但按 [stored] 优先排序的新列表
     */
    fun normalize(stored: List<String>, all: List<LabTool>): List<LabTool> {
        if (stored.isEmpty()) return all
        val byName = all.associateBy { it.name }
        val seen = LinkedHashSet<LabTool>(all.size)
        stored.forEach { name ->
            byName[name.trim()]?.let(seen::add)
        }
        // 未出现在持久化顺序里的工具（新增的）按声明顺序追加到末尾。
        all.forEach(seen::add)
        return seen.toList()
    }

    /** 把当前展示顺序编码为可持久化的枚举名列表。 */
    fun encode(order: List<LabTool>): List<String> = order.map { it.name }
}
