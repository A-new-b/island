package app.island.plus

data class InterestUi(
    val batches: List<InterestBatch> = emptyList(),
    val paused: Boolean = false,
    val tab: Int = 0, // 0 粘贴，1 GitHub，2 已导入
    val text: String = "",
    val username: String = "",
    val preview: List<InterestSeed> = emptyList(), // 未应用批量勾选的原始预览，随时可以恢复
    val excluded: Set<String> = emptySet(),
    val notice: String = "",
    val busy: Boolean = false,
    val hasMore: Boolean = false,
    val page: Int = 0,
    val previewing: Boolean = false,
    val live: Boolean = false // 找相似演示和真实结果走不同渠道
)
sealed interface InterestAction {
    data object Back : InterestAction // 预览回输入或关闭
    data class Tab(val tab:Int) : InterestAction
    data class Text(val value:String) : InterestAction
    data class Username(val value:String) : InterestAction
    data object Preview : InterestAction // 根据 tab 解析/读取
    data object More : InterestAction
    data object Cancel : InterestAction // 取消加载
    data class Tags(val id:String, val tags:List<String>) : InterestAction
    data class Topics(val excluded:Set<String>) : InterestAction
    data class Remove(val id:String) : InterestAction
    data object Confirm : InterestAction
    data object Resume : InterestAction
    data class Undo(val batchId:String) : InterestAction
    data class Similar(val seed:InterestSeed) : InterestAction // 打开独立找相似确认和结果面板
}
