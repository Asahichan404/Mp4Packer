package com.aaudio.mp4packer

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/**
 * 网盘上传辅助。
 *
 * 重要说明：
 * 夸克网盘、百度网盘都没有面向个人开发者的公开「上传 API」。
 * 官方开放平台需要企业资质 + OAuth 授权，个人无法接入；
 * 社区里流传的 Cookie 注入方式极易过期、触发风控甚至封号。
 *
 * 所以这里采用最稳妥的方式：调用 Android 系统分享（ACTION_SEND_MULTIPLE），
 * 把生成的 .mp4 直接推给已安装的夸克 / 百度网盘 App，由它们自己完成上传。
 * 不需要任何账号密码，也没有封号风险。
 */
object ShareHelper {

    /** 夸克网盘常见包名 */
    const val PKG_QUARK = "com.quark.browser"

    /** 百度网盘常见包名 */
    const val PKG_BAIDU = "com.baidu.netdisk"

    private fun uriOf(ctx: Context, file: File): Uri =
        FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)

    /** 目标 App 是否已安装 */
    fun isInstalled(ctx: Context, pkg: String): Boolean {
        return try {
            ctx.packageManager.getPackageInfo(pkg, 0) != null
        } catch (e: Exception) {
            false
        }
    }

    /**
     * 分享多个文件到指定 App。
     * @return true 表示系统接受并打开了分享面板
     */
    fun shareTo(ctx: Context, files: List<File>, targetPkg: String?, title: String): Boolean {
        val exist = files.filter { it.exists() && it.isFile }
        if (exist.isEmpty()) {
            Toast.makeText(ctx, "没有可分享的文件", Toast.LENGTH_SHORT).show()
            return false
        }

        return try {
            val uris = ArrayList<Uri>(exist.size)
            exist.forEach { uris.add(uriOf(ctx, it)) }

            val intent = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).apply {
                    type = "video/mp4"
                    putExtra(Intent.EXTRA_STREAM, uris[0])
                }
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "video/mp4"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                }
            }

            // 授予临时读取权限
            uris.forEach { u ->
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                @Suppress("DEPRECATION")
                ctx.grantUriPermission(targetPkg ?: ctx.packageName, u,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            // ClipData 兜底，部分 ROM 只认这个
            val clip = ClipData.newRawUri("mp4packer", uris[0])
            for (i in 1 until uris.size) {
                clip.addItem(ClipData.Item(uris[i]))
            }
            intent.clipData = clip

            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (targetPkg != null) {
                intent.setPackage(targetPkg)
            }

            val chooser = Intent.createChooser(intent, title).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            // 如果指定了包名，直接定向发送；否则弹选择器
            ctx.startActivity(if (targetPkg != null) intent else chooser)
            true
        } catch (e: Exception) {
            Toast.makeText(
                ctx,
                "无法打开分享：${e.message ?: e.javaClass.simpleName}",
                Toast.LENGTH_LONG
            ).show()
            false
        }
    }

    /** 通用分享（让用户自己选 App） */
    fun shareAny(ctx: Context, files: List<File>): Boolean {
        return shareTo(ctx, files, null, "选择要上传的网盘 App")
    }
}