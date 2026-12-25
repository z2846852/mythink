package com.z2846852.mysoul

/** A first visit opens actual photos, not a metadata-only calendar. Named dates/ranges survive upgrades. */
internal object AlbumBrowsePolicy {
    enum class Action { NONE, PERMISSION, RETRY, ALL }
    data class Notice(val message: String = "", val button: String = "", val action: Action = Action.NONE)

    fun initialScope(day: String?, start: String?, end: String?): GalleryDateScope = runCatching {
        when {
            !day.isNullOrBlank() -> GalleryDateScope(day=day)
            !start.isNullOrBlank() && !end.isNullOrBlank() -> GalleryDateScope(start=start,end=end)
            else -> GalleryDateScope(all=true)
        }
    }.getOrDefault(GalleryDateScope(all=true))

    fun notice(allowed: Boolean, full: Boolean, loading: Boolean, error: String, emptyLibrary: Boolean,
               scoped: Boolean, emptyResult: Boolean, filtered: Boolean): Notice = when {
        !allowed -> Notice("让 My Think 只读浏览你选择的照片和视频。不会上传、整理或删除原件。","选择可浏览的照片",Action.PERMISSION)
        loading -> Notice("正在读取可浏览的照片…")
        error.isNotBlank() -> Notice("暂时读不到手机相册。请检查授权，或稍后再试。","重新读取",Action.RETRY)
        emptyLibrary && !full -> Notice("当前授权范围里没有可浏览的照片。","重新选择照片",Action.PERMISSION)
        emptyLibrary -> Notice("还没有可浏览的照片或视频。拍摄后回到这里即可看到。","刷新",Action.RETRY)
        scoped && emptyResult && filtered -> Notice("没有符合当前搜索或筛选的照片。","清除筛选，查看照片",Action.ALL)
        scoped && emptyResult -> Notice("这个日期范围内没有可见照片。","查看全部日期",Action.ALL)
        !full -> Notice("仅显示已授权的照片和视频。","调整可浏览范围",Action.PERMISSION)
        else -> Notice()
    }
}
