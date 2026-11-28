package com.aaudio.mp4packer

import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom

/**
 * 打包引擎：把每个条目独立打包成一个 .mp4
 *
 * 单个条目的流程（严格对应原 shell 脚本）：
 *   步骤1 生成 64 字节随机文件 random.bin
 *   步骤2 zip4j 传统加密(ZIP_STANDARD，兼容 zip -P) -> layer1.zip
 *        - 先加入 random.bin
 *        - 文件：不带父路径，直接放根目录（等价 zip -j）
 *        - 文件夹：进入父目录递归添加，保留目录名作为根（等价 zip -r）
 *        然后重命名为 layer1.bin
 *   步骤3 zip4j 无压缩无密码(STORE) 把 layer1.bin 打包 -> <BASENAME>.zip
 *        移动到输出目录并改名为 <BASENAME>.mp4
 */
class PackEngine(
    private val workDir: File,
    private val outputDir: File,
    private val logger: (String) -> Unit
) {

    companion object {
        const val RANDOM_FILE_NAME = "random.bin"
        const val LAYER1_ZIP = "layer1.zip"
        const val LAYER1_BIN = "layer1.bin"
        private const val RANDOM_FILE_SIZE = 64
    }

    /** 中断标记，供取消使用 */
    @Volatile
    private var cancelled = false

    fun cancel() {
        cancelled = true
    }

    /**
     * 打包单个条目。返回最终输出的 mp4 文件。
     * @throws PackException 任何失败
     */
    fun packOne(item: PackItem, password: String): File {
        if (cancelled) throw PackException("已取消")

        val source = item.file
        if (!source.exists()) {
            throw PackException("路径不存在：${source.absolutePath}")
        }

        // 输出基础名 + 冲突避让
        val baseName = sanitizeBaseName(item.outputBaseName())
        val target = resolveTargetFile(baseName)
        logger("  输出名称：${target.name}")

        // 每个条目单独一份干净临时工作区
        val itemWork = File(workDir, "work_${System.nanoTime()}")
        ensureDir(itemWork)

        try {
            val randomFile = File(itemWork, RANDOM_FILE_NAME)
            val layer1Zip = File(itemWork, LAYER1_ZIP)
            val layer1Bin = File(itemWork, LAYER1_BIN)
            val outerZip = File(itemWork, "$baseName.zip")

            // ---------- 步骤 1/3 ----------
            logger("  步骤 1/3：生成 64 字节随机填充文件...")
            writeRandomFile(randomFile, RANDOM_FILE_SIZE)
            checkCancelled()

            // ---------- 步骤 2/3 ----------
            logger("  步骤 2/3：第一层加密压缩（大文件请耐心等待）...")
            buildLayer1(item, randomFile, layer1Zip, password)
            checkCancelled()

            if (!layer1Zip.exists() || layer1Zip.length() == 0L) {
                throw PackException("第一层压缩失败：layer1.zip 未生成或为空")
            }
            if (!layer1Zip.renameTo(layer1Bin)) {
                // 重命名失败就拷贝再删
                layer1Bin.delete()
                layer1Zip.copyTo(layer1Bin, overwrite = true)
                layer1Zip.delete()
            }
            // 清理随机文件，释放空间
            randomFile.delete()

            // ---------- 步骤 3/3 ----------
            logger("  步骤 3/3：第二层伪装压缩（STORE 不压缩）...")
            buildOuter(layer1Bin, outerZip)
            checkCancelled()

            if (!outerZip.exists() || outerZip.length() == 0L) {
                throw PackException("第二层压缩失败：输出包未生成或为空")
            }

            // 移动到输出目录并改名为 .mp4
            ensureDir(outputDir)
            if (target.exists()) target.delete()
            moveFile(outerZip, target)

            if (!target.exists()) {
                throw PackException("输出文件写入失败：${target.absolutePath}")
            }

            layer1Bin.delete()
            return target
        } finally {
            // 清理本条目临时目录
            itemWork.deleteRecursively()
        }
    }

    /**
     * 第一层：传统 ZIP 加密，包含 random.bin + 源内容
     */
    private fun buildLayer1(item: PackItem, randomFile: File, layer1Zip: File, password: String) {
        if (layer1Zip.exists()) layer1Zip.delete()

        val envParams = ZipParameters().apply {
            compressionMethod = CompressionMethod.DEFLATE
            isEncryptFiles = true
            encryptionMethod = EncryptionMethod.ZIP_STANDARD
            // ZIP_STANDARD 不涉及 AES 强度，但显式设置无害
        }

        val zipFile = ZipFile(layer1Zip, password.toCharArray())

        // 1) 先加入 random.bin（根目录）
        val randomParams = ZipParameters(envParams).apply {
            fileNameInZip = RANDOM_FILE_NAME
        }
        zipFile.addFile(randomFile, randomParams)
        checkCancelled()

        val source = item.file

        if (!item.isDirectory) {
            // 2a) 普通文件：不带父路径，等价 zip -j
            val fileParams = ZipParameters(envParams).apply {
                fileNameInZip = source.name
                isIncludeRootFolder = false
            }
            logger("    + ${source.name}")
            zipFile.addFile(source, fileParams)
        } else {
            // 2b) 文件夹：进入父目录递归添加，保留目录名作为根，等价 zip -r
            val parent = source.parentFile
                ?: throw PackException("无法获取父目录：${source.absolutePath}")
            val dirName = source.name

            val dirParams = ZipParameters(envParams).apply {
                // 关键：把父目录作为 root，让压缩包内路径以 目录名/... 开头
                rootFolderPath = parent.absolutePath + File.separator
                isIncludeRootFolder = true
                compressionMethod = CompressionMethod.DEFLATE
            }
            logger("    + $dirName/ （递归）")
            zipFile.addFolder(source, dirParams)
        }

        checkCancelled()
    }

    /**
     * 第二层：STORE 不压缩、无密码，仅打包
     */
    private fun buildOuter(layer1Bin: File, outerZip: File) {
        if (outerZip.exists()) outerZip.delete()

        val zipFile = ZipFile(outerZip) // 不传密码 = 无密码
        val params = ZipParameters().apply {
            compressionMethod = CompressionMethod.STORE
            isEncryptFiles = false
            fileNameInZip = LAYER1_BIN
        }
        zipFile.addFile(layer1Bin, params)
    }

    /**
     * 生成指定长度的随机文件（用 SecureRandom 模拟 /dev/urandom）
     */
    private fun writeRandomFile(target: File, size: Int) {
        val bytes = ByteArray(size)
        SecureRandom().nextBytes(bytes)
        FileOutputStream(target).use { out ->
            out.write(bytes)
            out.flush()
        }
    }

    /**
     * 处理文件名里的非法字符，避免输出失败
     */
    private fun sanitizeBaseName(raw: String): String {
        var name = raw.trim()
        if (name.isEmpty()) name = "pack_" + System.currentTimeMillis()
        // 只替换文件系统明确非法的字符
        name = name.replace(Regex("[/\\\\:*?\"<>|]"), "_")
        if (name == "." || name == "..") name = "pack_" + System.currentTimeMillis()
        return name
    }

    /**
     * 同名冲突时追加 _1 / _2 ...
     */
    private fun resolveTargetFile(baseName: String): File {
        ensureDir(outputDir)
        var candidate = File(outputDir, "$baseName.mp4")
        if (!candidate.exists()) return candidate

        var index = 1
        while (index < 10000) {
            candidate = File(outputDir, "${baseName}_$index.mp4")
            if (!candidate.exists()) {
                logger("  注意：输出目录已存在同名文件，改用 ${candidate.name}")
                return candidate
            }
            index++
        }
        throw PackException("无法为 $baseName 找到可用的输出文件名")
    }

    /**
     * 移动文件；跨分区时回退为拷贝+删除
     */
    private fun moveFile(src: File, dst: File) {
        ensureDir(dst.parentFile ?: outputDir)
        if (src.renameTo(dst)) return

        try {
            src.inputStream().use { input ->
                FileOutputStream(dst).use { output ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            }
            src.delete()
        } catch (e: Exception) {
            dst.delete()
            throw PackException("写入输出文件失败：${e.message}", e)
        }
    }

    private fun ensureDir(dir: File) {
        if (!dir.exists() && !dir.mkdirs()) {
            throw PackException("无法创建目录：${dir.absolutePath}")
        }
        if (!dir.isDirectory) {
            throw PackException("路径不是目录：${dir.absolutePath}")
        }
    }

    private fun checkCancelled() {
        if (cancelled) throw PackException("已取消")
    }
}

/**
 * 打包异常，带用户可读信息
 */
class PackException(message: String, cause: Throwable? = null) : Exception(message, cause)