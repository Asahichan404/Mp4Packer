package com.aaudio.mp4packer

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.TextUtils
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.aaudio.mp4packer.databinding.ActivityMainBinding
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var adapter: SelectionAdapter

    /** 统一的输出根目录：/storage/emulated/0/aaudio/yasuojiami */
    private lateinit var outputDir: File

    /** 临时工作区：/storage/emulated/0/aaudio/yasuojiami/temp */
    private lateinit var workDir: File

    private val isRunning = AtomicBoolean(false)

    private val logLines = StringBuilder()

    // 选择文件（多选）
    private val pickFilesLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNullOrEmpty()) return@registerForActivityResult
            addUris(uris, expectDirectory = false)
        }

    // 选择文件夹
    private val pickFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri == null) return@registerForActivityResult
            val file = uriToFileSafe(uri)
            if (file == null) {
                toast("无法解析该文件夹路径，请换一个文件夹试试")
                return@registerForActivityResult
            }
            if (!file.exists() || !file.isDirectory) {
                toast("该文件夹不可访问，请选择内部存储中的文件夹")
                return@registerForActivityResult
            }
            addItem(PackItem(file, isDirectory = true))
        }

    // Android 11+ 的「所有文件访问权限」请求
    private val allFilesLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            refreshPermissionBar()
            if (hasStoragePermission()) {
                toast("权限已授予，可以开始打包了")
            }
        }

    // Android 10 及以下的运行时权限
    private val legacyPermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            refreshPermissionBar()
            if (result.values.all { it }) {
                ensureDirs()
                toast("权限已授予，可以开始打包了")
            } else {
                toast("未授予存储权限，无法读取文件")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        outputDir = File(
            Environment.getExternalStorageDirectory(),
            "aaudio/yasuojiami"
        )
        workDir = File(outputDir, "temp")

        setupList()
        setupActions()
        setupLog()

        refreshPermissionBar()
        appendLog(getString(R.string.log_ready))
        appendLog(getString(R.string.log_output_hint, outputDir.absolutePath))
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionBar()
    }

    // ---------------------------------------------------------------- UI 初始化

    private fun setupList() {
        adapter = SelectionAdapter { item ->
            adapter.remove(item)
            onListChanged()
        }
        binding.rvItems.layoutManager = LinearLayoutManager(this)
        binding.rvItems.adapter = adapter
        onListChanged()
    }

    private fun setupActions() {
        binding.btnGrant.setOnClickListener { requestStoragePermission() }

        binding.btnAddFiles.setOnClickListener {
            if (checkPermissionOrHint()) {
                pickFilesLauncher.launch(arrayOf("*/*"))
            }
        }

        binding.btnAddFolder.setOnClickListener {
            if (checkPermissionOrHint()) {
                pickFolderLauncher.launch(null)
            }
        }

        binding.btnClearAll.setOnClickListener {
            if (isRunning.get()) return@setOnClickListener
            if (adapter.itemCount == 0) return@setOnClickListener
            adapter.clear()
            onListChanged()
            appendLog("已清空已选列表")
        }

        binding.btnStart.setOnClickListener { startPacking() }

        binding.btnOpenOutput.setOnClickListener { openOutputDir() }

        binding.btnCopyLog.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("log", binding.tvLog.text))
            toast("日志已复制")
        }
    }

    private fun setupLog() {
        // 日志可选中复制，便于排查
        binding.tvLog.setTextIsSelectable(true)
    }

    private fun onListChanged() {
        val count = adapter.itemCount
        binding.tvListTitle.text = getString(R.string.list_title_count, count)
        binding.tvEmpty.visibility = if (count == 0) View.VISIBLE else View.GONE
        binding.rvItems.visibility = if (count == 0) View.GONE else View.VISIBLE
    }

    /** 追加一行日志，滚动到底部 */
    private fun appendLog(line: String) {
        runOnUiThread {
            logLines.append(line).append('\n')
            binding.tvLog.text = logLines.toString()
            val sb = binding.logScroll
            sb.post { sb.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun clearLog() {
        runOnUiThread {
            logLines.setLength(0)
            binding.tvLog.text = ""
        }
    }

    // ---------------------------------------------------------------- 添加条目

    private fun addUris(uris: List<Uri>, expectDirectory: Boolean) {
        var added = 0
        var failed = 0
        uris.forEach { uri ->
            val file = uriToFileSafe(uri)
            if (file == null || !file.exists()) {
                failed++
                return@forEach
            }
            addItem(PackItem(file, isDirectory = file.isDirectory))
            added++
        }
        if (failed > 0) {
            appendLog(getString(R.string.log_add_failed, failed))
        }
        if (added > 0) {
            appendLog(getString(R.string.log_added, added, adapter.itemCount))
        }
    }

    private fun addItem(item: PackItem) {
        if (adapter.contains(item)) {
            toast("「${item.displayName()}」已在列表中")
            return
        }
        adapter.add(item)
        onListChanged()
        appendLog(getString(R.string.log_added, 1, adapter.itemCount))
    }

    /**
     * 把 SAF 的 content:// 转成真实文件路径。
     * 只有 "primary" 卷的路径能这样映射，其它情况返回 null 交给上层提示。
     */
    private fun uriToFileSafe(uri: Uri): File? {
        if (uri.scheme == "file") {
            return uri.path?.let { File(it) }
        }
        if (uri.scheme != "content") return null

        // 优先用文档 ID 解析（对 tree uri 也有效）
        val docId = try {
            android.provider.DocumentsContract.getTreeDocumentId(uri)
        } catch (e: Exception) {
            try {
                android.provider.DocumentsContract.getDocumentId(uri)
            } catch (e2: Exception) {
                null
            }
        }

        if (!TextUtils.isEmpty(docId)) {
            val id = docId!!
            // 形如 "primary:aaudio/yasuojiami"
            val split = id.split(":", limit = 2)
            if (split.size == 2) {
                val volume = split[0]
                val relative = split[1]
                val root = resolveVolumeRoot(volume) ?: return null
                return if (relative.isEmpty()) root else File(root, relative)
            }
            // 形如 "raw:/storage/emulated/0/..."
            if (id.startsWith("raw:")) {
                return File(id.removePrefix("raw:"))
            }
        }

        // 兜底：尝试用真实路径字段
        return uri.path?.let { p ->
            if (p.startsWith("/storage") || p.startsWith("/sdcard")) File(p) else null
        }
    }

    private fun resolveVolumeRoot(volume: String): File? {
        if (volume.equals("primary", ignoreCase = true)) {
            return Environment.getExternalStorageDirectory()
        }
        // 可移动存储卷：尝试常见挂载点
        val candidates = listOf(
            File("/storage/$volume"),
            File("/mnt/media_rw/$volume")
        )
        return candidates.firstOrNull { it.exists() && it.canRead() }
    }

    // ---------------------------------------------------------------- 权限

    private fun hasStoragePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                allFilesLauncher.launch(intent)
            } catch (e: Exception) {
                try {
                    allFilesLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                } catch (e2: Exception) {
                    toast("请到系统设置里手动开启存储权限")
                }
            }
        } else {
            val perms = mutableListOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
            legacyPermLauncher.launch(perms.toTypedArray())
        }
    }

    private fun checkPermissionOrHint(): Boolean {
        return if (hasStoragePermission()) {
            true
        } else {
            toast("请先授予存储权限")
            requestStoragePermission()
            false
        }
    }

    private fun refreshPermissionBar() {
        val granted = hasStoragePermission()
        binding.permissionBar.visibility = if (granted) View.GONE else View.VISIBLE
        if (!granted) {
            binding.tvPermission.text = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                getString(R.string.permission_hint_all_files)
            } else {
                getString(R.string.permission_hint_legacy)
            }
        }
    }

    private fun ensureDirs(): Boolean {
        return try {
            if (!outputDir.exists()) outputDir.mkdirs()
            if (!workDir.exists()) workDir.mkdirs()
            outputDir.exists() && outputDir.isDirectory
        } catch (e: Exception) {
            false
        }
    }

    // ---------------------------------------------------------------- 打包

    private fun startPacking() {
        if (isRunning.get()) return@startPacking

        val items = adapter.snapshot()
        if (items.isEmpty()) {
            toast("请先添加文件或文件夹")
            return
        }

        val password = binding.etPassword.text?.toString().orEmpty()
        if (password.isEmpty()) {
            toast("请输入密码")
            return
        }

        if (!checkPermissionOrHint()) return

        if (!ensureDirs()) {
            toast("无法创建输出目录，请检查存储权限")
            appendLog(getString(R.string.log_dir_failed, outputDir.absolutePath))
            return
        }

        clearLog()
        isRunning.set(true)
        setBusy(true)

        val total = items.size
        appendLog(getString(R.string.log_start, total))
        appendLog(getString(R.string.log_output_hint, outputDir.absolutePath))

        lifecycleScope.launch {
            var ok = 0
            var fail = 0
            val started = System.currentTimeMillis()

            for ((index, item) in items.withIndex()) {
                if (!isRunning.get()) {
                    appendLog(getString(R.string.log_cancelled))
                    break
                }

                val label = item.displayName()
                appendLog(getString(R.string.log_item_start, index + 1, total, label))

                val engine = PackEngine(
                    workDir = workDir,
                    outputDir = outputDir,
                    logger = { msg -> appendLog("    $msg") }
                )

                val result = try {
                    withContext(Dispatchers.IO) {
                        engine.packOne(item, password)
                    }
                } catch (t: Throwable) {
                    appendLog(getString(R.string.log_item_error, label, t.message ?: t.javaClass.simpleName))
                    null
                }

                if (result != null) {
                    ok++
                    appendLog(getString(R.string.log_item_done, result.name, result.length().toReadableSize()))
                } else {
                    fail++
                }
                val done = ok + fail
                runOnUiThread {
                    binding.progressBar.max = total
                    binding.progressBar.progress = done
                }
                appendLog(getString(R.string.log_progress, done, total))
            }

            val cost = (System.currentTimeMillis() - started) / 1000.0
            appendLog(getString(R.string.log_summary, ok, fail, String.format("%.1f", cost)))
            appendLog(getString(R.string.log_output_hint, outputDir.absolutePath))

            isRunning.set(false)
            setBusy(false)

            if (ok > 0) {
                toast("完成：成功 $ok 个" + if (fail > 0) "，失败 $fail 个" else "")
            } else {
                toast("全部失败，请查看日志")
            }
        }
    }

    private fun setBusy(busy: Boolean) {
        binding.btnStart.isEnabled = !busy
        binding.btnAddFiles.isEnabled = !busy
        binding.btnAddFolder.isEnabled = !busy
        binding.btnClearAll.isEnabled = !busy
        binding.etPassword.isEnabled = !busy
        binding.btnStart.text = getString(if (busy) R.string.btn_packing else R.string.btn_start)
        binding.progressBar.visibility = if (busy) View.VISIBLE else View.GONE
        if (!busy) {
            binding.progressBar.progress = 0
        }
    }

    // ---------------------------------------------------------------- 打开输出目录

    private fun openOutputDir() {
        if (!outputDir.exists()) outputDir.mkdirs()
        val uri = Uri.fromFile(outputDir)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "resource/folder")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            // 绝大多数设备没有能打开文件夹的 ACTION_VIEW，用文档 UI 兜底
            val fallback = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            try {
                startActivity(fallback)
                toast("请在文件管理器里进入：" + outputDir.absolutePath)
            } catch (e2: Exception) {
                toast("输出位置：" + outputDir.absolutePath)
            }
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        isRunning.set(false)
        super.onDestroy()
    }
}
