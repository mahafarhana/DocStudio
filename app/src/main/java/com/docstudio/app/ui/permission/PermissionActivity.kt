package com.docstudio.app.ui.permission

import android.Manifest
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.docstudio.app.R
import com.docstudio.app.data.AppPrefs
import com.docstudio.app.databinding.ActivityPermissionBinding
import com.docstudio.app.databinding.ItemPermissionBinding
import com.docstudio.app.permission.PermissionHelper
import com.docstudio.app.ui.common.applySystemBarInsets
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Point 8: guided storage-permission screen, only shown on Android 9 and older. */
class PermissionActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPermissionBinding

    private val storageLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        onPermissionResult()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPermissionBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemBarInsets(binding.root)

        setupRow(binding.permStorage, R.drawable.ic_save, R.string.perm_storage_title, R.string.perm_storage_desc) {
            storageLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }

        binding.btnContinue.setOnClickListener { finishOnboarding() }
        binding.btnSkip.setOnClickListener { finishOnboarding() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun setupRow(row: ItemPermissionBinding, icon: Int, title: Int, desc: Int, action: () -> Unit) {
        row.ivIcon.setImageResource(icon)
        row.tvTitle.setText(title)
        row.tvDesc.setText(desc)
        row.btnAction.setOnClickListener { action() }
    }

    private fun refresh() {
        val granted = PermissionHelper.hasLegacyWrite(this)
        val row = binding.permStorage
        row.btnAction.isEnabled = !granted
        row.btnAction.setText(if (granted) R.string.perm_allowed else R.string.perm_allow)
        if (granted) row.btnAction.setIconResource(R.drawable.ic_check) else row.btnAction.icon = null
        binding.btnContinue.setText(if (granted) R.string.perm_continue else R.string.perm_continue_limited)
    }

    private fun onPermissionResult() {
        refresh()
        val permanentlyDenied = !PermissionHelper.hasLegacyWrite(this) &&
            !shouldShowRequestPermissionRationale(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        if (permanentlyDenied) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.perm_denied_title)
                .setMessage(R.string.perm_denied_message)
                .setPositiveButton(R.string.perm_open_settings) { _, _ ->
                    startActivity(PermissionHelper.appSettingsIntent(this))
                }
                .setNegativeButton(R.string.action_cancel, null)
                .show()
        }
    }

    private fun finishOnboarding() {
        AppPrefs.onboardingDone = true
        finish()
    }
}
