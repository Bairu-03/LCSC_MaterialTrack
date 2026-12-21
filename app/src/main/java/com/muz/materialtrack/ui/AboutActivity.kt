package com.muz.materialtrack.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.muz.materialtrack.BuildConfig
import com.muz.materialtrack.R
import com.muz.materialtrack.databinding.ActivityAboutBinding

class AboutActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAboutBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityAboutBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val safeArea = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom)
            insets
        }

        binding.backButton.setOnClickListener { finish() }

        binding.version.text = getString(R.string.about_version, BuildConfig.VERSION_NAME)

        binding.copyright.text = getString(R.string.about_copyright, BuildConfig.VERSION_NAME)

        binding.githubLink.setOnClickListener {
            openUrl(getString(R.string.about_github_url))
        }
        binding.giteeLink.setOnClickListener {
            openUrl(getString(R.string.about_gitee_url))
        }
    }

    private fun openUrl(url: String) {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
}
