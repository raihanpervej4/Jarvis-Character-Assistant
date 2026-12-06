package com.jarvis.assistant.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.databinding.ActivityLicenseBinding
import com.jarvis.assistant.security.LicenseManager
import com.jarvis.assistant.util.ThemeManager

class LicenseActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLicenseBinding
    private val preferences by lazy { JarvisApp.instance.preferences }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivityLicenseBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ThemeManager.applyDynamicBackground(binding.root)

        binding.btnBackLicense.setOnClickListener { finish() }
        com.jarvis.assistant.ui.effects.Ui3dEffects.attach3dPressEffect(binding.btnActivateLicense)
        binding.tvLicenseStatus.text = LicenseManager.formatRemainingLabel(preferences)
        binding.tvLicenseWebsiteUrl.text = LicenseManager.LICENSE_WEBSITE_URL

        binding.btnActivateLicense.setOnClickListener {
            val rawKey = binding.etLicenseKey.text?.toString().orEmpty()
            val result = LicenseManager.redeemKey(preferences, rawKey)
            if (result.success) {
                binding.tvLicenseError.visibility = View.GONE
                binding.tvLicenseStatus.text = LicenseManager.formatRemainingLabel(preferences)
                Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                finish()
            } else {
                binding.tvLicenseError.text = result.message
                binding.tvLicenseError.visibility = View.VISIBLE
                Toast.makeText(this, result.message, Toast.LENGTH_SHORT).show()
            }
        }

        val openWebsite = View.OnClickListener {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(LicenseManager.LICENSE_WEBSITE_URL)))
            } catch (e: Exception) {
                Toast.makeText(this, "Could not open browser: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
        binding.btnGetLicenseWebsite.setOnClickListener(openWebsite)
        binding.tvLicenseWebsiteUrl.setOnClickListener(openWebsite)
    }
}
