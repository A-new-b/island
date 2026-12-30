package app.island.plus

import android.content.Context
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.MainThread

/** One Island work and its original profile. Callbacks must be Activity-free and synchronous. */
internal class OverlayFavorite(val title: String, val saved: () -> Boolean, val save: () -> Unit) {
    enum class Result { ADDED, ALREADY_SAVED, UNAVAILABLE }

    @MainThread
    fun add(): Result = try {
        if (saved()) Result.ALREADY_SAVED else {
            save()
            if (saved()) Result.ADDED else Result.UNAVAILABLE
        }
    } catch (_: RuntimeException) {
        Result.UNAVAILABLE
    }
}

/** The owner clears the listener when detaching the window, including on rotation. */
internal fun OverlayFavorite.star(context: Context, current: () -> Boolean): TextView {
    val item = TextView(context).apply {
        gravity = Gravity.CENTER
        includeFontPadding = false
        textSize = 24f
        setTextColor(0xFFFFDD82.toInt())
    }
    val work = "《" + title.replace('\n', ' ').trim() + "》"
    fun render(selected: Boolean) {
        item.isSelected = selected
        item.text = if (selected) "★" else "☆"
        item.contentDescription = if (selected) "已收藏孤岛原作$work" else "收藏孤岛原作$work"
    }
    render(runCatching { saved() }.getOrDefault(false))
    item.setOnClickListener {
        if (!it.isAttachedToWindow || !current()) return@setOnClickListener
        val result = add()
        render(result != OverlayFavorite.Result.UNAVAILABLE)
        val message = when (result) {
            OverlayFavorite.Result.ADDED -> "已收藏$work"
            OverlayFavorite.Result.ALREADY_SAVED -> "$work 已在收藏中"
            OverlayFavorite.Result.UNAVAILABLE -> "未能收藏$work，请回岛重试"
        }
        Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
    }
    return item
}
