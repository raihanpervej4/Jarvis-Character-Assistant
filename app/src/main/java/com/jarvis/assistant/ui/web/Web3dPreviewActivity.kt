package com.jarvis.assistant.ui.web

import android.annotation.SuppressLint
import android.content.ContentValues
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.jarvis.assistant.databinding.ActivityWeb3dPreviewBinding
import java.io.File

class Web3dPreviewActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_FILE_PATH = "extra_file_path"
        const val EXTRA_SITE_TITLE = "extra_site_title"
    }

    private lateinit var binding: ActivityWeb3dPreviewBinding
    private var htmlFilePath: String = ""

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityWeb3dPreviewBinding.inflate(layoutInflater)
        setContentView(binding.root)

        htmlFilePath = intent.getStringExtra(EXTRA_FILE_PATH).orEmpty()
        val siteTitle = intent.getStringExtra(EXTRA_SITE_TITLE).orEmpty().ifBlank { "3D Website Preview" }
        binding.tvWeb3dTitle.text = siteTitle

        binding.btnBackWeb3d.setOnClickListener { finish() }
        binding.btnSaveWeb3d.setOnClickListener { exportToDownloads(siteTitle) }

        val ws: WebSettings = binding.webView3dSite.settings
        ws.javaScriptEnabled = true
        ws.domStorageEnabled = true
        ws.allowFileAccess = true

        val file = File(htmlFilePath)
        if (file.exists()) {
            binding.webView3dSite.loadUrl("file://${file.absolutePath}")
        } else {
            Toast.makeText(this, "Generated 3D website file missing.", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun exportToDownloads(title: String) {
        val source = File(htmlFilePath)
        if (!source.exists()) return
        val safeName = title.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "myra_3d" }
        val fileName = "${safeName}_3d_site.html"
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "text/html")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        source.inputStream().use { it.copyTo(out) }
                    }
                    Toast.makeText(this, "Saved to Downloads/$fileName", Toast.LENGTH_LONG).show()
                    return
                }
            }
            val dst = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), fileName)
            source.copyTo(dst, overwrite = true)
            Toast.makeText(this, "Saved to ${dst.absolutePath}", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Export failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        (binding.webView3dSite as? WebView)?.destroy()
        super.onDestroy()
    }
}
