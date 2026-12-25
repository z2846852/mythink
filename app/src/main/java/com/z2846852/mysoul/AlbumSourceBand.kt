package com.z2846852.mysoul

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/** The same two source tabs on either side. Selecting a source never starts an upload. */
internal object AlbumSourceBand {
    fun create(host: Activity, computer: Boolean): LinearLayout {
        fun dp(n: Int) = ThinkTabChrome.dp(host,n)
        fun pill(color: Int) = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat(); setColor(color)
        }
        val row = LinearLayout(host).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = pill(SoulColors.panel)
            setPadding(dp(2),0,dp(2),0)
        }
        listOf(false to "手机",true to "电脑").forEach { (pc,label) ->
            val selected = pc == computer
            val view = TextView(host).apply {
                text = label; textSize = 14f; gravity = Gravity.CENTER
                isSelected = selected; isFocusable = true
                contentDescription = label + "相册" + if(selected) "，当前来源" else "，切换来源"
                setTextColor(if(selected) SoulColors.text else SoulColors.muted)
                if(selected){ background = pill(SoulColors.selected); setTypeface(typeface,Typeface.BOLD) }
                else setOnClickListener {
                    ThinkTabChrome.open(host, if(pc) ThinkLastTab.COMPUTER else ThinkLastTab.GALLERY)
                }
            }
            row.addView(view, LinearLayout.LayoutParams(0,dp(48),1f))
        }
        return row
    }
}
