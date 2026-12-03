package com.offnote.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.offnote.shared.AboutScreen
import com.offnote.shared.AboutText
import com.offnote.shared.OffnoteTheme

/** App name, version, license, privacy line and the owner's open decisions. */
class AboutActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        secureWindow()
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        val text = AboutText(
            title = getString(R.string.about_title),
            backDescription = getString(R.string.about_back),
            appLine = getString(R.string.about_app_line, getString(R.string.app_name), version),
            licenseLabel = getString(R.string.about_license_label),
            license = getString(R.string.about_license),
            privacyLabel = getString(R.string.about_privacy_label),
            privacy = getString(R.string.about_privacy),
            changesLabel = getString(R.string.about_changes_label),
            changes = resources.getStringArray(R.array.about_changes).toList(),
            decisionsLabel = getString(R.string.about_decisions_label),
            decisions = resources.getStringArray(R.array.about_decisions).toList(),
            decisionsFooter = getString(R.string.about_decisions_footer),
        )
        setContent {
            OffnoteTheme { AboutScreen(text, onBack = { finish() }) }
        }
    }
}
