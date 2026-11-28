package com.aaudio.mp4packer

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File


/**
 * 文件夹多选对话框。
 *
 * Android 系统的文件夹选择器（OpenDocumentTree）在系统层面只支持「单选一个目录」，
 * 没有任何官方契约能一次返回多个目录。所以这里的做法是：
 *
 *   1. 用户仍然用系统选择器选一个「父目录」；
 *   2. 本对话框列出该父目录下的所有子文件夹，逐个勾选；
 *   3. 也可以勾选「把父目录本身作为一个条目」。
 *
 * 这样在体验上就实现了「一次操作批量选择多个文件夹」。
 */
object FolderPickerDialog {

    /**
     * @param parentDir 用户在系统选择器里选中的父目录
     * @param singleSelect 只允许选一个（用于选择输出目录）
     * @param title 对话框标题
     * @param onConfirm 确认时回调选中的文件夹列表
     */
    fun show(
        ctx: Context,
        parentDir: File,
        singleSelect: Boolean = false,
        title: String = "选择文件夹（可多选）",
        onConfirm: (List<File>) -> Unit
    ) {
        val children: List<File> = (parentDir.listFiles { f: File -> f.isDirectory && f.canRead() } ?: emptyArray())
            .sortedBy { it.name.lowercase() }

        if (children.isEmpty()) {
            // 没有子文件夹，直接把这个目录本身交回去
            onConfirm(listOf(parentDir))
            return
        }

        val density = ctx.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density + 0.5f).toInt()

        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(4))
        }

        // 父目录信息
        val header = TextView(ctx).apply {
            text = if (singleSelect) {
                "父目录：${parentDir.absolutePath}\n请选择一个文件夹"
            } else {
                "父目录：${parentDir.absolutePath}\n勾选需要打包的文件夹（可多选）"
            }
            textSize = 11.5f
            setTextColor(Color.parseColor("#FF6B7280"))
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        content.addView(
            header,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // 快捷按钮行：全选 / 全不选
        // 单选模式下不需要「全选」
        val quickRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(4), 0, dp(2))
            if (singleSelect) visibility = View.GONE
        }
        val btnAll = TextView(ctx).apply {
            text = "全选"
            textSize = 12f
            setTextColor(Color.parseColor("#FF3D5AFE"))
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        val btnNone = TextView(ctx).apply {
            text = "全不选"
            textSize = 12f
            setTextColor(Color.parseColor("#FF6B7280"))
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        quickRow.addView(btnAll)
        quickRow.addView(btnNone)
        content.addView(
            quickRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val boxes = ArrayList<Pair<CheckBox, File>>()

        // 父目录本身作为一个可选项
        val selfBox = CheckBox(ctx).apply {
            text = if (singleSelect) {
                "（直接用 ${parentDir.name} 这个目录）"
            } else {
                "（就是把 ${parentDir.name} 整个文件夹作为一个条目）"
            }
            textSize = 12.5f
            setTextColor(Color.parseColor("#FF202124"))
        }
        if (singleSelect) {
            selfBox.setOnCheckedChangeListener { _, checked ->
                if (checked) boxes.forEach { (b, _) -> b.isChecked = false }
            }
        }
        content.addView(
            selfBox,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val scroll = ScrollView(ctx).apply {
            isFillViewport = false
        }
        val listBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        children.forEach { dir ->
            val childCount = dir.list()?.size ?: 0
            val box = CheckBox(ctx).apply {
                text = "${dir.name}  ($childCount 项)"
                textSize = 13f
                setTextColor(Color.parseColor("#FF202124"))
                setPadding(0, dp(2), 0, dp(2))
            }
            boxes.add(box to dir)
            if (singleSelect) {
                // 单选模式：勾一个就清掉其它的
                box.setOnCheckedChangeListener { _, checked ->
                    if (checked) {
                        boxes.forEach { (b, _) -> if (b !== box) b.isChecked = false }
                        selfBox.isChecked = false
                    }
                }
            }
            listBox.addView(
                box,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }

        scroll.addView(listBox)

        // 文件夹多的时候限制高度，避免对话框撑爆屏幕
        val listHeight = if (children.size > 8) dp(300) else ViewGroup.LayoutParams.WRAP_CONTENT
        content.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, listHeight)
        )

        btnAll.setOnClickListener {
            boxes.forEach { it.first.isChecked = true }
        }
        btnNone.setOnClickListener {
            boxes.forEach { it.first.isChecked = false }
            selfBox.isChecked = false
        }

        var dialogRef: AlertDialog? = null

        // 自定义标题，避免默认透明底
        val titleBar = TextView(ctx).apply {
            text = title
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#FF1B1D22"))
            setBackgroundColor(Color.WHITE)
            setPadding(dp(20), dp(18), dp(20), dp(6))
        }

        val builder = AlertDialog.Builder(ctx)
            .setCustomTitle(titleBar)
            .setView(content)
            .setNegativeButton("取消", null)
            .setPositiveButton("确定", null)

        val dialog = builder.create()
        dialogRef = dialog
        dialog.setOnShowListener {
            // 给对话框一个不透明的白色背景，任何主题下文字都清晰
            dialog.window?.setBackgroundDrawable(ColorDrawable(Color.WHITE))
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setTextColor(Color.parseColor("#FF3D5AFE"))
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
                .setTextColor(Color.parseColor("#FF6B7280"))

            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val picked = ArrayList<File>()
                if (selfBox.isChecked) picked.add(parentDir)
                boxes.forEach { (box, dir) -> if (box.isChecked) picked.add(dir) }
                if (picked.isEmpty()) {
                    // 什么都没选时，默认使用父目录，避免空操作
                    picked.add(parentDir)
                }
                dialogRef?.dismiss()
                onConfirm(picked)
            }
        }
        dialog.show()
    }

    /**
     * 一个极简的「输入新文件夹名」对话框，用于自定义输出目录时新建目录。
     */
    fun askFolderName(
        ctx: Context,
        initial: String,
        onConfirm: (String) -> Unit
    ) {
        val density = ctx.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density + 0.5f).toInt()

        val wrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(6), dp(20), dp(4))
        }

        val hintView = TextView(ctx).apply {
            text = "输入文件夹名称（不存在会自动创建）"
            textSize = 11.5f
            setTextColor(Color.parseColor("#FF6B7280"))
        }
        val edit = EditText(ctx).apply {
            setText(initial)
            setSelection(text.length)
            inputType = InputType.TYPE_CLASS_TEXT
            textSize = 14f
            setTextColor(Color.parseColor("#FF1B1D22"))
            setHintTextColor(Color.parseColor("#FF9AA0A6"))
            setHint("例如 aaudio/output")
        }

        wrap.addView(hintView)
        wrap.addView(
            edit,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val titleBar = TextView(ctx).apply {
            text = "新建子目录"
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#FF1B1D22"))
            setBackgroundColor(Color.WHITE)
            setPadding(dp(20), dp(18), dp(20), dp(6))
        }

        val dialog = AlertDialog.Builder(ctx)
            .setCustomTitle(titleBar)
            .setView(wrap)
            .setNegativeButton("取消", null)
            .setPositiveButton("创建", null)
            .create()

        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(ColorDrawable(Color.WHITE))
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setTextColor(Color.parseColor("#FF3D5AFE"))
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
                .setTextColor(Color.parseColor("#FF6B7280"))
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = edit.text?.toString().orEmpty().trim()
                if (name.isEmpty()) {
                    edit.error = "名称不能为空"
                    return@setOnClickListener
                }
                if (name.contains('/') || name.contains("\\")) {
                    edit.error = "名称不能包含斜杠"
                    return@setOnClickListener
                }
                dialog.dismiss()
                onConfirm(name)
            }
        }
        dialog.show()
    }
}
