package com.aaudio.mp4packer

import java.io.File

/**
 * 一个待打包条目：可以是一个文件，也可以是一个文件夹。
 */
data class PackItem(
    val file: File,
    val isDirectory: Boolean
) {
    /** 显示用的名字 */
    fun displayName(): String = file.name

    /**
     * 计算输出基础名（不含 .mp4 后缀），规则与原脚本一致：
     * - 单个文件：取文件名去掉最后一个扩展名
     * - 文件夹：直接取文件夹名
     * - 兼容隐藏文件 / 无扩展名文件
     */
    fun outputBaseName(): String {
        if (isDirectory) return file.name

        val fileName = file.name
        val dot = fileName.lastIndexOf('.')
        // 前缀为空的（如 .hidden）或没有点的，都视为整体名字
        return if (dot > 0) fileName.substring(0, dot) else fileName
    }

    /**
     * 粗略计算体积，用于日志提示大文件
     */
    fun sizeBytes(): Long {
        if (!isDirectory) return file.length()
        var total = 0L
        file.walkTopDown().forEach { if (it.isFile) total += it.length() }
        return total
    }
}

/**
 * 把字节数变成可读字符串
 */
fun Long.toReadableSize(): String {
    if (this < 1024) return "${this} B"
    val kb = this / 1024.0
    if (kb < 1024) return String.format("%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format("%.1f MB", mb)
    val gb = mb / 1024.0
    return String.format("%.2f GB", gb)
}