package com.example.miniav

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import kotlin.concurrent.thread

/** Arayuz ve raporlama. */
class MainActivity : Activity() {
    private val scanner by lazy { ScanAgent(this) }
    private val signatures = SignatureAgent()
    private val behavior by lazy { BehaviorAgent(this) }
    private val quarantine by lazy { QuarantineAgent(this) }
    private lateinit var report: LinearLayout
    private var restoring: File? = null
    private var busy = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        report = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun kurulumIzniIsteyenler() {
    report.removeAllViews()
    line("Denetleniyor...")
    work {
        val pm = packageManager
        val izin = android.Manifest.permission.REQUEST_INSTALL_PACKAGES
        val apps = pm.getInstalledPackages(
            android.content.pm.PackageManager.GET_PERMISSIONS
        )
            .filter { it.requestedPermissions?.contains(izin) == true }
            .map {
                val ad = it.applicationInfo?.loadLabel(pm) ?: it.packageName
                "$ad (${it.packageName})"
            }
            .sorted()

        runOnUiThread {
            line("${apps.size} uygulama bu izni talep ediyor")
            apps.forEach { line(it) }
        }
    }
    }    root.setOnApplyWindowInsetsListener { v, insets ->
            val b = insets.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(b.left + 32, b.top + 32, b.right + 32, b.bottom + 32)
            insets
        }
        root.addView(button("Klasor tara") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 1)
        })
        root.addView(button("Uygulamalari denetle") { checkApps() })
        root.addView(button("Karantina") { showQuarantine() })
        root.addView(ScrollView(this).apply { addView(report) })
        setContentView(root)
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { if (!busy) action() }
    }

    private fun line(msg: String) = TextView(this).apply { text = msg; textSize = 18f }
        .also { report.addView(it) }

    private fun work(job: () -> Unit) {
        busy = true
        thread {
            runCatching(job).onFailure { e -> runOnUiThread { line("Hata: ${e.message}") } }
            runOnUiThread { busy = false }
        }
    }

    private fun scan(tree: Uri) {
        report.removeAllViews()
        line("Taraniyor...")
        work {
            val files = scanner.files(tree)
            var skipped = 0
            val found = files.mapNotNull { item ->
                if (item.size > MAX_SIZE) { skipped++; return@mapNotNull null }
                val data = runCatching { quarantine.read(item.uri) }.getOrNull()
                if (data == null) { skipped++; return@mapNotNull null }
                val name = signatures.match(data)
                if (name != null) Finding(item, name, true)
                else behavior.file(item.name)?.let { Finding(item, it, false) }
            }
            runOnUiThread {
                line("${files.size} dosya, ${found.size} bulgu, $skipped atlandi")
                found.forEach { show(it) }
            }
        }
    }

    private fun show(f: Finding) {
        val tag = if (f.malicious) "ZARARLI" else "SUPHELI"
        line("[$tag] ${f.item.name} (${f.reason})")
        if (f.malicious) report.addView(button("Karantinaya al: ${f.item.name}") {
            confirm("${f.item.name} sifrelenip kaldirilsin mi?") {
                work {
                    quarantine.isolate(f.item)
                    runOnUiThread { line("Karantinaya alindi: ${f.item.name}") }
                }
            }
        })
    }

    private fun confirm(msg: String, yes: () -> Unit) {
        AlertDialog.Builder(this).setMessage(msg)
            .setPositiveButton("Evet") { _, _ -> yes() }
            .setNegativeButton("Hayir", null).show()
    }

    private fun checkApps() {
        report.removeAllViews()
        line("Denetleniyor...")
        work {
            val apps = behavior.riskyApps()
            runOnUiThread {
                line("${apps.size} uygulamayi gozden gecirin (zararli oldugu anlamina gelmez)")
                apps.forEach { line(it) }
            }
        }
    }

    private fun showQuarantine() {
        report.removeAllViews()
        val files = quarantine.list()
        if (files.isEmpty()) line("Karantina bos")
        files.forEach { file ->
            val name = file.name.substringAfter("__")
            report.addView(button("Geri yukle: $name") {
                restoring = file
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/octet-stream")
                    .putExtra(Intent.EXTRA_TITLE, name), 2)
            })
        }
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (result != RESULT_OK) return
        if (request == 1) scan(uri)
        val file = restoring ?: return
        if (request == 2) work {
            quarantine.restore(file, uri)
            runOnUiThread { showQuarantine() }
        }
    }
}
